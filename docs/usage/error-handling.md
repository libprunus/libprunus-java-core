# Error handling

libprunus separates **what an error is** from **how it appears on a transport**. An error's identity — a stable code plus a transport-neutral category — lives in `libprunus-core` and knows nothing about HTTP or gRPC. A transport-specific *outlet* maps that identity onto the wire; `libprunus-spring` provides the Spring MVC outlet.

## 1. The core model

Error identity is three small types in `libprunus-core`, with no dependency on any transport.

`ErrorCode` is a stable identity:

```java
public interface ErrorCode {
    String code();            // stable, machine-readable identifier, e.g. "ORDER_NOT_FOUND"
    ErrorCategory category(); // transport-neutral category; each outlet maps it to a wire status
}
```

`ErrorCategory` is a fixed set whose members follow gRPC's canonical status codes (`google.rpc.Code`): `INVALID_ARGUMENT`, `FAILED_PRECONDITION`, `UNAUTHENTICATED`, `PERMISSION_DENIED`, `NOT_FOUND`, `CONFLICT`, `RESOURCE_EXHAUSTED`, `UNAVAILABLE`, `INTERNAL`. A category carries *semantics*, not a wire status — turning it into an HTTP status is the outlet's job (§2). Borrowing gRPC's vocabulary keeps the model transport-neutral.

Declare your own codes as an enum:

```java
public enum OrderError implements ErrorCode {
    ORDER_NOT_FOUND(ErrorCategory.NOT_FOUND),
    DUPLICATE_ORDER(ErrorCategory.CONFLICT);

    private final ErrorCategory category;

    OrderError(ErrorCategory category) {
        this.category = category;
    }

    @Override public String code() { return name(); }
    @Override public ErrorCategory category() { return category; }
}
```

Raise one deliberately with `ApiErrorException`:

```java
throw new ApiErrorException(
        OrderError.ORDER_NOT_FOUND,
        "Order 42 was not found",   // caller-facing detail — localized by the outlet, else used as-is
        cause);                     // optional Throwable — never surfaced; log it here if it matters
```

The message must be safe for a caller to read: no PII, secrets, SQL, or internal exception text. Internal diagnostics belong in the `cause`. The one code libprunus itself ships is `FallbackErrorCode.INTERNAL`, stamped on otherwise-unclassified failures.

## 2. The Spring MVC outlet

For servlet web apps, `libprunus-spring` auto-configures the Spring MVC outlet: `ApiErrorHandler`, a `@RestControllerAdvice` at `Ordered.LOWEST_PRECEDENCE` extending `ResponseEntityExceptionHandler`. It renders an error identity as an [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) `ProblemDetail` and ensures every response carries a `code`.

It maps each `ErrorCategory` to an HTTP status:

| `ErrorCategory`                           | HTTP status                 |
| ----------------------------------------- | --------------------------- |
| `INVALID_ARGUMENT`, `FAILED_PRECONDITION` | `400 Bad Request`           |
| `UNAUTHENTICATED`                         | `401 Unauthorized`          |
| `PERMISSION_DENIED`                       | `403 Forbidden`             |
| `NOT_FOUND`                               | `404 Not Found`             |
| `CONFLICT`                                | `409 Conflict`              |
| `RESOURCE_EXHAUSTED`                      | `429 Too Many Requests`     |
| `UNAVAILABLE`                             | `503 Service Unavailable`   |
| `INTERNAL`                                | `500 Internal Server Error` |

An `ApiErrorException` becomes an `application/problem+json` body:

```json
{ "status": 404, "title": "Not Found", "detail": "Order 42 was not found",
  "instance": "/orders/42", "code": "ORDER_NOT_FOUND" }
```

- `status`, `title`, `detail`, `instance` are standard `ProblemDetail` fields; `instance` is set automatically to the request path.
- **No `type` is emitted.** `type` defaults to `about:blank` and is omitted on serialization — the outlet deliberately leaves it unset and gives the problem-identification role to `code` (a stable token beats a dereferenceable URI for a client).
- **`code`** is the identity's `code()`, unchanged when a human-facing `title`/`detail` is reworded.
- **`detail`** starts from the exception's safe message but is resolved through the `MessageSource` (keyed by `problemDetail.` + the stable `code`, with the request `Locale`) when a bundle provides one — so business detail is localizable, falling back to the message as passed.

### Framework exceptions and validation

Built-in Spring MVC exceptions (binding, unreadable body, `404 NoResourceFoundException`, `405 HttpRequestMethodNotSupportedException`, content-type mismatches, …) keep their framework-assigned status and get a status-derived `code` (the reason name such as `NOT_FOUND`, or the raw number for non-standard statuses). Because the advice extends `ResponseEntityExceptionHandler`, they keep their correct status instead of collapsing into a generic `500`. Any other exception becomes `500` with `code` `INTERNAL` and no internal message in the body.

Bean-validation failures additionally carry a field-level `errors` array — one entry per violation with a resolved `detail` and a JSON:API-style `source` locating it: a JSON Pointer for request-body fields, a parameter name for query/path parameters, or a header name:

```json
{ "status": 400, "title": "Bad Request", "detail": "Invalid request content.",
  "instance": "/orders", "code": "BAD_REQUEST",
  "errors": [
    { "detail": "must not be blank",                  "source": { "pointer": "/name" } },
    { "detail": "must be greater than or equal to 0", "source": { "parameter": "page" } }
  ] }
```

Both `@Valid @RequestBody` (`MethodArgumentNotValidException`) and constraints on `@RequestParam` / `@PathVariable` / `@RequestHeader` (`HandlerMethodValidationException`) are covered — body fields use `source.pointer` (a JSON Pointer), query/path parameters use `source.parameter`, headers use `source.header` — each locator carries the declared wire name (the annotation's `value`, e.g. `X-Tenant`, falling back to the argument name when the annotation is unnamed). The `source` object and its three members come from JSON:API, not from RFC 9457 — which has no `source` wrapper at all — so `pointer` follows JSON:API and is a **bare** RFC 6901 JSON Pointer such as `/items/0/name`: no `#` prefix, and therefore no percent-encoding to undo. Only the two characters RFC 6901 reserves are escaped, `/` as `~1` and `~` as `~0`, which matters because a map key is runtime data rather than a compile-time property name and may contain either; decode them in the reverse order, `~1` before `~0`. One deliberate deviation: JSON:API defines `parameter` for query parameters only and offers no member for a path segment, so `source.parameter` carries both here. Each `detail` is resolved through the `MessageSource` with the request `Locale`, honouring your `messages.properties` and i18n, with the constraint's default message as fallback. The rejected value is never echoed (no PII or injection reflection) and no constraint code is exposed — the top-level `code` already carries the branch identity. A class-level or cross-field constraint (no single field path) appears as a `detail`-only entry with no `source`.

### Method-security denials

An `AccessDeniedException` from method security (`@PreAuthorize` and friends) is thrown *inside* the dispatcher, where `ApiErrorHandler`'s `Exception` catch-all would render it as a generic `500`. A dedicated advice — ordered ahead of that catch-all — rethrows it untouched instead, so it unwinds to `ExceptionTranslationFilter` and the security chain answers. The same goes for `AuthenticationCredentialsNotFoundException`, method security's signal that the context holds no `Authentication` at all (as when `anonymous` is disabled). Any `AccessDeniedException` your own code throws inside the dispatcher is handed back too — it gets the same treatment as a denial the framework raised. A `BadCredentialsException` from your own login endpoint, by contrast, is deliberately *not* intercepted: that is a business signal and stays yours to handle, which by default means `ApiErrorHandler`'s catch-all renders it as a `500` with `code` `INTERNAL` and logs it — so handle it, or map it, yourself. One subtlety follows from how Spring resolves handlers: if the exception type does not match, the resolver walks the cause chain, so an exception merely *caused by* an `AccessDeniedException` is handed off as well — where it used to become a logged `500`, it now becomes whatever the chain answers for the underlying denial.

The advice renders nothing on purpose. What the caller sees is Spring Security's decision, taken by an `AccessDeniedHandler` and an `AuthenticationEntryPoint` that live in the filter chain and are not reachable from an advice:

- an **anonymous or remembered** caller goes to the entry point — `401` with a `WWW-Authenticate` challenge under `httpBasic`, a `302` to the login page under `formLogin`, and on Boot's default chain (which enables both) whichever of the two content negotiation picks;
- a **fully authenticated** caller lacking the authority goes to the `AccessDeniedHandler` — a bare `403` by default, an RFC 6750 bearer error under `oauth2ResourceServer`, or a step-up challenge when the denial names a missing *factor* authority (an authority-based decision, as `@Secured` and `@RolesAllowed` produce; a `@PreAuthorize` expression yields no authority list and so never triggers it);
- your own `exceptionHandling().accessDeniedHandler(...)` or `authenticationEntryPoint(...)` applies here exactly as it does at filter level, so method-security and URL-level denials no longer diverge.

Which of those carries a `code` depends on *how* the chain commits the response. Only `sendError` triggers the container's ERROR dispatch and so reaches the `/error` path below: `AccessDeniedHandlerImpl` (unless you gave it an `accessDeniedPage`, which forwards instead), `Http403ForbiddenEntryPoint` and `BasicAuthenticationEntryPoint` use it, and their responses read

```json
{ "timestamp": "2026-07-09T12:00:00.000+00:00", "status": 403,
  "error": "Forbidden", "path": "/admin-only", "code": "FORBIDDEN" }
```

— Boot's error shape, the same one a filter-level `403` already has, not `problem+json`. The other outcomes never reach `/error`: `formLogin` answers a `302` through `sendRedirect`, and several components commit with `response.setStatus(...)`, answering a **bodyless status with no `code` at all** — `BearerTokenAuthenticationEntryPoint` and `BearerTokenAccessDeniedHandler` under `oauth2ResourceServer`, and, inside `httpBasic`'s default `DelegatingAuthenticationEntryPoint`, `HttpStatusEntryPoint` for a request carrying `X-Requested-With: XMLHttpRequest`. That is Spring Security's contract, not something the outlet can stamp; it applies to filter-level denials exactly the same way. To render denials as `problem+json` yourself, add a `@RestControllerAdvice` with an explicit higher-priority `@Order` (§3).

Auto-configured for a servlet web application that has Spring MVC, Spring Security and its servlet filter chain (`spring-security-web`) on the classpath — without the filter there is nothing to hand an exception back to, and without Spring MVC there is no catch-all to get ahead of.

**Known cost.** Handing an exception back only works because `ExceptionTranslationFilter` wraps the dispatcher and catches the exception as it unwinds; where that filter is not in the request's chain — a path covered by no `SecurityFilterChain`, or a `MockMvc` test built without `apply(springSecurity())` — the exception reaches the container instead, and that `500` is never logged by the outlet (below).

### Logging

The outlet logs at `ERROR` — with the cause — whenever it maps a response to `5xx`: an unexpected exception (the `Exception` catch-all), or an `ApiErrorException` whose category is `INTERNAL`/`UNAVAILABLE`. So a `500` the outlet renders never goes unrecorded, whether deliberate or accidental. The one gap is a security exception handed back to the filter chain (above): when no `ExceptionTranslationFilter` wraps the dispatcher, the container's `500` never passes through here. `4xx` is not logged, and that is the rule rather than a gap: the outlet logs only where the response body carries nothing the caller can act on. A `4xx` body already carries the `code` and the detail, so the caller has been told; the cause is yours to log at the throw site, which still holds the business context — the tenant, the upstream response — that reaches the outlet as a bare `Throwable`. Spring's own resolver does emit a `DEBUG` line per resolved exception, but it renders the exception's `toString()` only, so do not look there for the cause.

### The `/error` fallback

`ApiErrorHandler` only sees exceptions that leave the `DispatcherServlet`. Errors raised **before or outside** it — in a servlet `Filter`, inside the Spring Security filter chain, or committed as a raw status via `response.sendError(...)` — are forwarded by the container to Spring Boot's `/error`. So that they still carry a `code`, the outlet auto-configures `CodeStampingErrorAttributes`, which adds the status-derived `code` to Boot's `/error` attributes:

```json
{ "timestamp": "2026-07-09T12:00:00.000+00:00", "status": 500,
  "error": "Internal Server Error", "path": "/boom", "code": "INTERNAL_SERVER_ERROR" }
```

Only `code` is added — every other Boot attribute is untouched, so the Whitelabel error page renders unchanged. This body is `application/json` with Boot's field names (`error`, `path`), not `ProblemDetail`'s — the shared `code` is the one field a client relies on across both paths. It is registered ahead of Boot's `ErrorMvcAutoConfiguration` so it replaces the default `DefaultErrorAttributes`.

## 3. Overriding the Spring MVC defaults

Every handler backs off as soon as you supply your own bean:

- Define your own `ApiErrorHandler` bean (or a higher-priority `@RestControllerAdvice`) → the auto-configured one steps aside (`@ConditionalOnMissingBean`).
- Define any `ErrorAttributes` bean → `CodeStampingErrorAttributes` is not registered (`@ConditionalOnMissingBean(ErrorAttributes.class)`).
- Take security exceptions back from `SecurityHandOffAdvice` in one of two ways: give a `@RestControllerAdvice` of your own an explicit higher-priority `@Order` — this advice sits ahead of `LOWEST_PRECEDENCE`, so one carrying no `@Order` loses to it, and this is how you render denials as `problem+json`; or drop `SecurityHandOffAutoConfiguration` via `spring.autoconfigure.exclude`, which returns denials to the `Exception` catch-all and its `500`. Subclassing the advice is *not* a rendering hook: the overridable method is `void` and has no access to the response, and a second `@ExceptionHandler` for the same type fails context startup as ambiguous.

The `ErrorCategory` → HTTP status mapping is fixed in `ApiErrorHandler` with no configuration hook; to change it, replace the `ApiErrorHandler` bean wholesale (subclassing and overriding is the least-effort route).

## 4. Consuming the contract

A client branches on the HTTP status, exactly as REST intends: a `2xx` body deserializes into your domain type; a `4xx`/`5xx` body deserializes into a `ProblemDetail`. Modern clients wire this once — they do not hand-check every call. With Spring's `RestClient`:

```java
try {
    Order order = restClient.get().uri("/orders/{id}", id).accept(MediaType.APPLICATION_JSON).retrieve().body(Order.class);
} catch (RestClientResponseException ex) {
    ProblemDetail problem = ex.getResponseBodyAs(ProblemDetail.class);
    String code = (String) problem.getProperties().get("code");   // branch on this
    ...
}
```

The error branch reads only `code` — the stable field — never the human-facing `title`/`detail`. Both the `problem+json` path and the `/error` path carry `code`, so the same branch handles either. The exception is a response Spring Security commits with `response.setStatus(...)` rather than `sendError` (§Method-security denials): it has no body at all, so a client must still fall back to the bare status. A deliberate `ApiErrorException` always carries *your* `code`, whichever status it maps to. Only a `500` the library had to classify itself is ambiguous: an exception reaching the catch-all inside the dispatcher emits `INTERNAL`, while a failure the dispatcher never saw (a filter, the security chain, the container) emits the status-derived `INTERNAL_SERVER_ERROR` on `/error` — a client branching on generic server failure should accept both.

When the caller is itself a JVM/Spring service, share the `ErrorCode` enum (it lives in transport-neutral `libprunus-core`, not tied to Spring): the client matches `code` back to the enum type-safely instead of comparing strings.

## 5. Beyond the dispatcher

Everything above covers exceptions that reach the dispatcher (or `/error`). A few layers sit outside it — servlet filters, async and scheduled work, and the JVM itself — owned by your application, not the library. The rule across them: catch `Exception` where you can act; **let `Error` fall through** to the JVM handler, which records and halts, leaving recovery to a restart.

### Filter exceptions

A servlet `Filter` runs before the `DispatcherServlet`, so `@ControllerAdvice` cannot see its exceptions; they unwind to the container and are forwarded to `/error`, where `CodeStampingErrorAttributes` already stamps a `code`. To render them as the same `ProblemDetail`, delegate to the shared resolver:

```java
class ProblemDetailFilter extends OncePerRequestFilter {
    private final HandlerExceptionResolver resolver;
    ProblemDetailFilter(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) {
        this.resolver = resolver;
    }
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (Exception ex) {
            resolver.resolveException(request, response, null, ex);
        }
    }
}
```

Register it near the front of the chain — it only catches filters downstream of it.

### @Async

A `void` `@Async` exception is routed to an `AsyncUncaughtExceptionHandler` (default: log at `ERROR`); a `Future`-returning one bypasses it — observe the future yourself. `@EnableAsync` permits only one `AsyncConfigurer`, so override the handler there. Mind a Boot 3.5+/4.x trap: Boot renamed its executor bean to `applicationTaskExecutor`, but Spring's `@Async` still resolves the default executor by the name `taskExecutor` — so a configurer that leaves `getAsyncExecutor()` null silently drops Boot's pool for a per-call `SimpleAsyncTaskExecutor` ([spring-boot#47897](https://github.com/spring-projects/spring-boot/issues/47897)). Wire Boot's executor back:

```java
@Configuration
@EnableAsync
class AsyncConfig implements AsyncConfigurer {
    private final Executor executor;
    AsyncConfig(@Qualifier("applicationTaskExecutor") Executor executor) {
        this.executor = executor;
    }
    @Override
    public Executor getAsyncExecutor() {
        return executor;   // reconnect Boot's pool; otherwise @Async falls back to SimpleAsyncTaskExecutor
    }
    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return (ex, method, params) ->
            LoggerFactory.getLogger("async").error("Uncaught @Async exception in {}", method, ex);
    }
}
```

### @Scheduled

On Spring's default scheduler an uncaught `Exception` is **logged and the task keeps running** — the risk is a buried exception, not a stalled schedule. (A raw `ScheduledExecutorService.scheduleAtFixedRate` is the opposite: one exception suppresses all later runs.) To act on failures while letting `Error` escape:

```java
@Component
class SchedulerErrorHandling implements ThreadPoolTaskSchedulerCustomizer {
    @Override
    public void customize(ThreadPoolTaskScheduler scheduler) {
        scheduler.setErrorHandler(throwable -> {
            if (throwable instanceof Error error) throw error;
            LoggerFactory.getLogger("scheduled").error("Scheduled task failed", throwable);
        });
    }
}
```

### JVM-level (framework-agnostic)

Pure JVM — applies to any Java process, including one using only `libprunus-core` without Spring. Set a record-and-halt default handler at startup:

```java
Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
    LoggerFactory.getLogger("jvm").error("Uncaught exception in thread {}", thread.getName(), throwable);
    if (throwable instanceof Error) {
        Runtime.getRuntime().halt(70);   // immediate; skips shutdown hooks — JVM state is untrustworthy
    }
});
```

It fires only for exceptions that reach a thread's top — not ones a framework swallowed or captured into a `Future`. For `OutOfMemoryError`, prefer JVM flags (`-XX:+ExitOnOutOfMemoryError`); they miss library-thrown OOM like "Direct buffer memory", so **a container liveness probe is the mandatory backstop**.

### The dividing line

| Layer | Library today | Yours |
|---|---|---|
| filter | forwarded to `/error`, `code` stamped | `OncePerRequestFilter` → `handlerExceptionResolver` for the same `ProblemDetail` |
| `@Async` | — | your `AsyncConfigurer`; observe futures yourself |
| `@Scheduled` | — | `ThreadPoolTaskSchedulerCustomizer` + `ErrorHandler` (catch `Exception`, re-throw `Error`) |
| JVM | — | `setDefaultUncaughtExceptionHandler` + OOM flags + liveness probe |
