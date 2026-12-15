# HTTP transport for libprunus-ai

`libprunus-ai-http` carries `libprunus-ai` calls over HTTP/1.1 with Apache HttpClient 5 (async client, pinned through the Spring Boot
dependency management). It sends one frozen request per exchange, bounds everything it reads, and reports every
ending as a closed `TransportExchange.Result`. It never decides whether a call is sent again. See [ai.md](ai.md) for the
client and [ai-openai.md](ai-openai.md) for a protocol adapter that uses this transport.

Use the transport through `ModelClient`. Its service provider, `HttpTransportFactory`, is an internal entry point used by
`ServiceLoader`.

## Wiring

```kotlin
dependencies {
    implementation(platform(libs.libprunus.bom))
    runtimeOnly(libs.libprunus.ai.http)
}
```

`libprunus-ai-openai` and `libprunus-spring` already depend on it at runtime. `ModelClient.Builder.build()` loads the transport
with `ServiceLoader` and needs exactly one `ProtocolTransportFactory` on the class path whose `artifact()` is `libprunus-ai-http`
at the same version as `libprunus-ai`. For a named application, deploy `libprunus-ai-http` on the runtime class path so
`ServiceLoader` can discover its provider. If Apache HttpClient is on the module path, launch with
`--add-modules org.apache.httpcomponents.client5.httpclient5` so the JVM resolves it and the automatic HttpCore modules.
Provider discovery can fail with these fixed `IllegalArgumentException` messages:

| Situation | Message |
| --- | --- |
| No provider on the class path | `Transport provider is missing` |
| More than one provider | `Transport provider is ambiguous` |
| Provider artifact differs from `libprunus-ai-http` | `Transport artifact does not match` |
| Provider cannot be loaded | `Transport provider could not be loaded` |

The refusal rule behind each (`NOT_CONFIGURED`, `DUPLICATE`, `BINDING`, `FAILED`) is recorded only in the DEBUG log, not in the
exception.

## Creating the transport

`ModelClient.Builder.build()` assembles a `TransportConfiguration` from the registrations it holds and opens the transport.
The transport supports waiting for send capacity through `SendOptions.Capacity.WAIT`.

- **Ownership.** The transport shuts down the scheduler on termination or assembly failure. The deployer owns the
  credential sources.
- **Assembly refusals.** `ModelClient.Builder.build()` reports transport assembly failures with an `IllegalArgumentException`
  with no cause and one of these messages, after closing the clients it started and the configuration's inputs:
  - `Exclusive endpoint requires verified registration`: an endpoint has a `SlotRegistration` whose exclusive limits are empty, or
    the configuration has no `SlotCoordinator`, or the coordinator cannot read one of the slots.
  - `Large response threshold must be positive`: `LargeResponsePermits.thresholdBytes()` is zero or negative.
  - `HTTP transport assembly failed`: any other failure while building the clients.
- **Optional inputs.** Set `firstWriteObservation`, `traceContextSource` and `slotCoordinator` on `ModelClient.Builder` when the
  deployment supplies them.

## Endpoints and TLS

Register each endpoint with `ModelClient.Builder.endpoint(EndpointRegistration)`.

```java
EndpointRegistration endpoint = EndpointRegistration.builder()
        .destination(new DestinationBinding(
                new EndpointId("example-endpoint"),
                new ReceiverId("example-receiver"),
                new AccountId("example-account")))
        .origin(URI.create("https://api.example.com"))
        .region("example-region")
        .authentication(EndpointAuthentication.none())
        .sendDomain(new SendDomain("example-send"))
        .quotaDomain(new QuotaDomain("example-quota"))
        .cacheDomain(new CacheDomain("example-cache"))
        .isolation(CacheIsolation.SHARED)
        .connectTimeout(Duration.ofSeconds(5))
        .proxy(new ProxyTarget(new InetSocketAddress("proxy.example.com", 3128)))
        .build();
```

- **Origin.** `EndpointRegistration` accepts only `http` or `https`, with no user info, query, fragment or path (a lone `/` is
  allowed), a port from 1 to 65535, and a valid address literal if the host is one. The request goes to that origin: the `Host`
  field is its authority and the request target is the frozen request's path. Only HTTP/1.1 is used; protocol upgrade is off.
- **Proxy.** `ProxyTarget` names a plain-HTTP forward proxy. An `http` origin is sent in absolute form to the proxy; an
  `https` origin is tunnelled with `CONNECT`. Proxy authentication is off. If the proxy refuses the tunnel the exchange ends as
  `StoppedBeforeHandoff` with `HandoffStopReason.AUTHORITY`, and nothing of the original request, its credential or its trace
  context is sent to the proxy.
- **Trust.** Without `ModelClient.Builder.tlsContext(EndpointId, SSLContext)` an `https` origin is verified with the JVM's default `SSLContext`
  and HttpClient's built-in host name check (for an address-literal origin the certificate must carry that address). With
  `tlsContext`, the caller's `SSLContext` is used as given, together with the same host name check.
- **Client sharing.** Endpoints with the same proxy address and connect timeout and no `tlsContext` share one HttpClient and its
  pool. An endpoint with `tlsContext` always has a client of its own, even when its context equals another endpoint's.
- **Credentials.** Register a `CredentialSourceId` on each authenticated endpoint and supply the corresponding
  `CredentialSource` to the client. Assembly resolves the source without fetching a credential. Each eligible send
  borrows the current value once for its model through `CredentialSource.useOnce`. There is no background publication,
  credential reference or generation setting. Only explicit `none` skips the source. If the source supplies no value,
  the exchange stops with `CREDENTIALS` and never falls back to an anonymous request.
- **Authentication fields.** Bearer mode prefixes the supplied value with `Bearer ` in `Authorization`. A named raw
  header uses the supplied value directly. Protocol-selected `API_KEY` uses it directly in `x-api-key`. Only C0 and DEL
  are refused in the value. Empty values and whitespace are preserved. The sender clears the shared header value
  across request copies and wipes the borrowed array before the callback returns.

## Concurrency and pooling

- **Admission limit.** Concurrency is bounded by `SendCapacityPool`, set with `ModelClient.Builder.maximumConcurrentExchanges(int)`
  (positive, required). An exchange holds one unit from reservation until it completes. The unit is finished as `NOT_HANDED_OFF`
  when nothing was handed off, `UNKNOWN` for an `Uncertain` result and `FINISHED` otherwise.
- **Reservation.** `tryReserve` returns an empty `Optional` when the transport is not open, the original is cancelled or its window
  is closed, capacity is full, or the original already issued a ticket. `awaitReservation` waits for capacity within the earlier of
  the start and total windows and gives up on cancellation or shutdown. A `Ticket` is single use; an unspent ticket expires with the
  window and frees its unit.
- **HttpClient pool.** The module sets no pool size. Each client uses HttpClient's `PoolingAsyncClientConnectionManager` defaults:
  25 connections in total and 5 per route. HTTP/1.1 carries one exchange per connection, so more than 5 concurrent exchanges to one
  origin wait for a pooled connection. HttpClient's connection request timeout (3 minutes) is left at its default; the call window
  bounds the wait first when it is shorter. Idle connections are kept for the server's `Keep-Alive` timeout or, without one, for
  HttpClient's default of 3 minutes.
- **Threads.** I/O runs on daemon platform threads named `prunus-http-N`. Waits for a large-response permit run on virtual threads.
  Deadlines run on the scheduler in the configuration, which `ModelClient.Builder` creates with a single thread.
- **Large responses.** When the declared length exceeds `LargeResponsePermits.thresholdBytes()`, or an unknown-length body is about
  to cross it, the transport stops granting receive credit and keeps the bytes the I/O layer has already read (the credit
  granted plus HttpCore's own input buffers) with the paused body until `LargeResponsePermits.acquire` returns
  `PermitResult.Acquired`, then replays them. `WindowClosed` and `Cancelled` close the exchange. A permit is
  released exactly once, on every ending. A provider that throws or returns no result ends the exchange as `Uncertain`.

## Timeouts and call windows

A call carries a `CallWindow` (`CallWindow.starting(Duration)` or `CallWindow.following(Supplier<Remaining>)`) with a total time
and an optional start time, and may carry an absolute `notAfter` instant.

- **Start window.** The start time is how long the exchange may take to reach a proven handoff. Handoff is proven by a
  `FirstWriteFact` from `FirstWriteObservation` (`HandoffBasis.VERIFIED_FIRST_WRITE`) or by a response status line
  (`HandoffBasis.TRUSTED_RESPONSE`). Until then the deadline is the earlier of start and total; afterwards only the total applies.
- **Absolute bound.** `notAfter` shortens the start time. The transport samples the UTC clock and the monotonic clock of the
  configuration and uses the earliest remaining value, so a clock step in either direction can close the window but never extend it.
- **Reaching a deadline.** Before the request is handed to HttpClient the result is `NotStarted`, with
  `START_WINDOW_CLOSED` when the start time is zero and `TOTAL_WINDOW_CLOSED` otherwise. Afterwards it is `Uncertain`, with
  `ObservationProblem.START_UNPROVEN` added when the handoff is unproven.
- **Connect timeout.** `EndpointRegistration.connectTimeout` (required, positive) is applied as HttpClient's connect timeout.
- **Body idle.** `ReceptionLimits.bodyIdle` (default 10 seconds) is armed when the response head arrives and renewed by each body
  chunk. Expiry ends the exchange as `Uncertain` with `ObservationProblem.BODY_IDLE`, unless the total window is already spent.
- **No other timeouts.** The module sets no socket or response timeout; before the response head only the windows apply.

## Retries

The transport never retries and never sends a request twice.

- HttpClient's automatic retries, redirect handling, authentication, cookies, connection state and content compression are
  disabled when the client is built.
- A request written to a reused connection whose peer drops it ends as `Uncertain`; it is not replayed on another connection.
- An `OriginalAttempt` yields at most one ticket and a ticket one submission. A second `submit` of the same ticket completes as
  `StoppedBeforeHandoff` with `ADMISSION`.
- Whether to send again is decided by the caller. With `RetryAfterInspection.INSPECT` (what `ModelClient` uses) the response's
  `Retry-After` is parsed, its kind is recorded in `TransportEvidence.retryAfter()` and the delay can reach
  `CallOutcome.TurnedAway`; with `OMIT` it is not looked at.

## Request bounds

- **Frozen request.** The request is a `FrozenRequest`: one of `GET`, `POST` or `DELETE`, an origin-form path, headers and a body.
  `FrozenRequest.Builder` bounds the target and header block (8,192 and 32,768 by default) and
  `ModelClient.Builder.frozenRequestBytes` bounds the body. The body is sent with a fixed `Content-Length`, never chunked.
- **Revalidation.** At submit the transport checks header count against `ConstructionBounds.items()` and each field against
  `ConstructionBounds.headerFieldBytes()`. A failure ends the exchange as `StoppedBeforeHandoff` with `ADMISSION`.
- **Owned headers.** Frozen requests and call policies reserve `Authorization`, `Proxy-Authorization`, `Traceparent`, `Tracestate`, `Baggage`,
  `Host`, `Connection`, `Proxy-Connection`, `Content-Length`, `Transfer-Encoding`, `TE`, `Trailer`, `Upgrade`, `Expect`,
  `Accept-Encoding` or `Cookie`. The transport adds `Accept-Encoding: identity`, the authentication field when required,
  and `traceparent` and `tracestate` from `TransportConfiguration.TraceContextSource` when one is set and returns a context for the exchange.
- **Wire order.** The transport appends `Accept-Encoding: identity` after the frozen headers, followed by trace headers,
  fixed call policy headers, per-call values in the writer's order and finally the authentication field when required.
  A policy refusal stops the exchange with `ADMISSION` before credentials are used. Repeated non-owned names
  produce separate header lines.
- **Header encoding.** Header text is sent as ISO-8859-1 with the frozen spelling, order and whitespace kept.
  The sender does not preflight credential encoding. A codec failure is a transport failure.

## Response bounds

A submission carries `ReceptionLimits`. The transport enforces all of them before bytes reach the protocol sink:

| Limit | Default | Effect when exceeded |
| --- | ---: | --- |
| `headerCount` | 100 | `ReceptionRefusal.HEADER_COUNT` |
| `headerBytes` | 32,768 | `ReceptionRefusal.PARSER` for a line over the parser limit, `ObservationProblem.RECEIVE_LIMIT` for a received block over it |
| `wireBytes`, `decodedBytes` | 201,392,128 | `ObservationProblem.RECEIVE_LIMIT` |
| `records` | 1,024 | `ObservationProblem.RECEIVE_LIMIT` |
| `recordBytes` | 8,388,608 (capped by the frozen byte budget) | `ObservationProblem.RECEIVE_LIMIT` |
| `bodyIdle` | 10 seconds | `ObservationProblem.BODY_IDLE` |

The defaults are those of `ReceptionLimits.Builder`; the limits in force come from the route's registered constraints.

- **Parser envelope.** Each HttpClient, shared by the endpoints grouped on it, is built with a maximum header count equal to the
  largest `headerCount` among those endpoints' reception profiles and a maximum line length equal to the larger of HttpCore's
  default (8,192) and the largest `headerBytes` among them. A submission whose limits exceed the envelope of its endpoint ends as
  `StoppedBeforeHandoff` with `ADMISSION`; a response that exceeds it is a `PARSER` refusal.
- **Other refusals.** A final status outside 100 to 599 is `ReceptionRefusal.STATUS`. A `Content-Encoding` other than `identity` is
  `ReceptionRefusal.CONTENT_CODING`. Informational (1xx) responses are ignored. A sink answering `RecordDisposition.STOP` ends the
  body early and the result is still `Received`, with no `ReceiveStop`.
- **Ledger.** Every `Result` reports `wireBytesAdmitted`, `decodedBytesAdmitted` and `recordsAdmitted`, which are zero when no body
  was consumed, and `receiveStop`, an `Optional<ReceiveStop>`: `VERIFIED_EOF` when the body ended inside its limits,
  `BUDGET_STOP` when a limit stopped it, and empty when a sink stopped it or no body was consumed.
- **Reception refusal outcome.** A refusal ends the exchange as `Uncertain`, carrying the problem listed with its
  `ReceptionRefusal` constant below.

## Redirects

No redirect is followed, so a `Location` is never requested and no credential follows it. Any 3xx final response becomes
`TransportExchange.Redirected` and then `CallOutcome.Redirected`, carrying a `RedirectResponse` with the status, the received
headers and the body. The body is bounded by the smallest of `recordBytes`, `wireBytes` and `decodedBytes`, and does not enter the
protocol sink.

## Cancellation and shutdown

- **Cancelling a call.** `SendOptions.Builder.cancellation(CancellationSignal)` takes a signal such as
  `CancellationSource.signal()`. Cancelling before a ticket exists refuses the reservation; after it, a ticket is cancelled and its
  `submit` completes as `StoppedBeforeHandoff` with `CANCELLED`. Cancelling an exchange in flight closes it: HttpClient's hard
  cancellation kills the connection (it is not returned to the pool), and the result is `Uncertain` once the request was handed
  to HttpClient, `StoppedBeforeHandoff` with `CANCELLED` before that.

```java
CancellationSource cancellation = CancellationSource.create();
SendOptions options = SendOptions.builder()
        .window(CallWindow.starting(Duration.ofSeconds(60)))
        .cancellation(cancellation.signal())
        .capacity(SendOptions.Capacity.WAIT)
        .build();
// from another thread:
cancellation.cancel();
```

- **`shutdown()`.** Graceful and idempotent. New reservations are refused and waiting reservations give up; issued tickets stay
  usable until they are spent or expire, and exchanges run to completion. When none is left the clients are closed and the workers
  stopped. `ModelClient.shutdown()` stops admission and calls this.
- **`close()`.** Forced and safe to repeat. It cancels issued tickets, closes every exchange as above and waits up to
  `ConstructionBounds.publicationCloseTimeout()` (10 seconds by default) for termination.
- **Termination.** `isTerminated()` and `awaitTermination(Duration)` become true when the clients are closed, the `prunus-http`
  threads and permit waiters have ended and the scheduler has terminated. `ModelClient.awaitTermination(Duration)` also waits for
  its observers.

## Failure outcomes

`TransportExchange.Result` is a sealed type with five variants; `ModelClient.send` maps them to `CallOutcome`, a sealed
interface of `Answered`, `ToolCalls`, `Refused`, `TurnedAway`, `Uncertain`, `Redirected`, `NotStarted` and `StoppedBeforeHandoff`.

| Result | Meaning | `CallOutcome` |
| --- | --- | --- |
| `Received` | A response ended inside its limits | Decoded by the protocol into `Answered`, `ToolCalls`, `Refused` or `TurnedAway`; `Uncertain` when the handoff is unproven, the body did not reach `VERIFIED_EOF`, or decoding fails |
| `Redirected` | A 3xx response | `Redirected` |
| `NotStarted` | The windows closed before execute | `NotStarted` for `START_WINDOW_CLOSED` and `TOTAL_WINDOW_CLOSED`; `StoppedBeforeHandoff` with `AUTHORITY` for `ATTEMPT_CLOSED` and `ATTEMPT_UNAVAILABLE` |
| `StoppedBeforeHandoff` | Nothing was handed off | `StoppedBeforeHandoff` with the same reason |
| `Uncertain` | The request may have reached the peer | `Uncertain`, plus a late first-write stage |

`NotStartedReason` is `START_WINDOW_CLOSED`, `TOTAL_WINDOW_CLOSED`, `ATTEMPT_CLOSED`, `ATTEMPT_UNAVAILABLE`.
The last two come from `TransportSubmission.PreExecute`, which asks the caller at the last moment (`ALLOW`, `CLOSED` or
`UNAVAILABLE`; a thrown exception or `null` counts as `UNAVAILABLE`).

`HandoffStopReason` has eleven constants: `CREDENTIALS`, `CANCELLED`, `AUTHORITY`, `COOLDOWN`, `ADMISSION`, `CLIENT_CLOSED`,
`FINANCIAL_ADMISSION`, `HANDOFF_PROOF_REGISTRATION_REFUSED`, `HANDOFF_PROOF_REGISTRATION_UNAVAILABLE`,
`BATCH_ATTEMPT_CONSUMPTION_CLOSED` and `BATCH_ATTEMPT_CONSUMPTION_UNAVAILABLE`. The transport produces four:

- `CREDENTIALS` means the credential handoff failed before execution, including an unavailable source or a value
  containing C0 or DEL.
- `CANCELLED`: the original was cancelled, the transport is closing, or the ticket was cancelled.
- `AUTHORITY`: a connection authorization refused (below) or a proxy refused `CONNECT`.
- `ADMISSION`: any other refusal before handoff. These are an unknown destination, a response envelope the endpoint cannot
  honour, a request or trace context that fails revalidation, a spent or foreign ticket, a slot that is not held as registered,
  and an unexpected failure while preparing.

`Uncertain` carries a `TransportEvidence` problem set. These are the `ObservationProblem` constants; the transport emits
`RECEIVE_LIMIT`, `RESPONSE_INVALID`, `BODY_IDLE`, `START_UNPROVEN` and `TRANSPORT_UNKNOWN`, and the others come from protocol
decoding:

`RESPONSE_INVALID`, `IDENTITY_MISMATCH`, `TERMINAL_MISSING`, `TERMINAL_CONFLICT`, `ORDER_INVALID`, `RECEIVE_LIMIT`,
`OBSERVATION_LIMIT`, `BODY_IDLE`, `START_UNPROVEN`, `TRANSPORT_UNKNOWN`.

`ReceptionRefusal` maps each refusal to its problem: `STATUS` and `CONTENT_CODING` to `RESPONSE_INVALID`; `HEADER_COUNT`
and `PARSER` to `RECEIVE_LIMIT`. Any other failure after execute (a refused or reset connection, a failed TLS
handshake, a peer that closes early, a failed host name check) carries `TRANSPORT_UNKNOWN` and nothing else: the cause is not kept,
because the transport cannot prove the request was not written.

### Connection authorization

An internal transport submission may carry a `ConnectionAuthorization`. Before the first request byte is written on the selected connection (a fresh
or a reused one) the transport offers it a `ConnectionObservation` with the exchange, the destination, a connection identity and the
resolved peer; behind a proxy the peer is the proxy socket and `proxyTarget()` holds the registered authority. The answer is a
`ConnectionAuthorization.Decision`: `ALLOW`, `DENY` or `UNAVAILABLE`. An exception or `null` counts as `UNAVAILABLE`. Only `ALLOW`
lets the write go ahead. The observation is refused as unavailable when the peer address, route or authority do not match the
registered origin. If the connection changes while the decision runs, the write is refused. Each refusal ends the exchange as
`StoppedBeforeHandoff` with `AUTHORITY` and is logged once per exchange as `Refused by <rule> (connection authorization)`, where the rule is
`authority failure` (`ConnectionAuthorization.Refusal.DENIED`), `missing authority result` (`UNAVAILABLE`) or `binding`
(`CONNECTION_CHANGED`).

## Logging

The module has no logger of its own. Refusals are recorded through `libprunus-ai` at DEBUG as `Refused by <rule> (<subject>)` on the
loggers `org.libprunus.ai.logging.RuleRefusal` and `org.libprunus.ai.outcome`. The rule and subject are fixed text; a message never
holds a URL, header, body, credential, address or exception text. Events from the transport:

- assembly refusals listed under [Creating the transport](#creating-the-transport);
- reception refusals (`STATUS`, `CONTENT_CODING`, `HEADER_COUNT`, `PARSER`);
- connection authorization refusals;
- a mismatched or spent ticket (`RESERVATION_MISMATCH`, subject `send ticket`);
- reactor exceptions recorded as `FAILED` with the fixed subject `model transport`, without the exception text.
- failed releases of the HTTP client, scheduler or large-response permit
  (`RELEASE_DELIVERY_FAILED`), which do not stop the remaining closes.

Registrations and observations print a fixed type name from `toString()`, never their contents.

The transport disables the HttpClient wire logging decorator. The credential header renders as `[redacted]` even if
HttpClient logs a request after the handoff. Other headers can contain sensitive policy or response values.
Keep these loggers off when handling sensitive data.

```xml
<logger name="org.apache.hc.client5.http.headers" level="OFF" />
<logger name="org.apache.hc.client5.http.wire" level="OFF" />
```
