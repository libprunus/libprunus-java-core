package org.libprunus.spring.error;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.error.ApiErrorException;
import org.libprunus.core.error.ErrorCategory;
import org.libprunus.core.error.FallbackErrorCode;
import org.springframework.context.MessageSource;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.context.NoSuchMessageException;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Library fallback that renders every exception reaching the dispatcher as an RFC 9457
 * {@link ProblemDetail} carrying a stable {@code code}: an {@link ApiErrorException} maps its
 * {@link ErrorCategory} to an HTTP status; built-in Spring MVC exceptions keep their own status; any
 * other exception becomes a generic INTERNAL problem whose body never carries the internal message
 * (full diagnostics are only logged). Registered at {@link Ordered#LOWEST_PRECEDENCE} so an
 * application's own {@code @ControllerAdvice} always takes precedence; the auto-configuration backs
 * off via {@code @ConditionalOnMissingBean}, and because this extends
 * {@link ResponseEntityExceptionHandler} Boot's own {@code ProblemDetailsExceptionHandler} (when
 * enabled) backs off too.
 */
@Order(Ordered.LOWEST_PRECEDENCE)
@RestControllerAdvice
public class ApiErrorHandler extends ResponseEntityExceptionHandler {

    private static final String CODE_PROPERTY = StatusErrorCode.PROPERTY;
    private static final String ERRORS_PROPERTY = "errors";

    @ExceptionHandler(ApiErrorException.class)
    public @Nullable ResponseEntity<Object> handleApiError(ApiErrorException exception, WebRequest request) {
        HttpStatus status = httpStatusFor(exception.errorCode().category());
        String code = exception.errorCode().code();
        if (status.is5xxServerError()) {
            logger.error("ApiErrorException [" + code + "] mapped to " + status, exception);
        }
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setDetail(resolveDetail(code, exception.getMessage()));
        problem.setProperty(CODE_PROPERTY, code);
        return handleExceptionInternal(exception, problem, new HttpHeaders(), status, request);
    }

    @ExceptionHandler(Exception.class)
    public @Nullable ResponseEntity<Object> handleUnexpected(Exception exception, WebRequest request) {
        logger.error("Unhandled exception mapped to a generic INTERNAL problem detail", exception);
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        problem.setProperty(CODE_PROPERTY, FallbackErrorCode.INTERNAL.code());
        return handleExceptionInternal(
                exception, problem, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = exception.updateAndGetBody(getMessageSource(), LocaleContextHolder.getLocale());
        problem.setProperty(
                ERRORS_PROPERTY, errorsFrom(exception.getBindingResult().getAllErrors()));
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException exception,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        List<Map<String, Object>> errors = new ArrayList<>();
        for (ParameterValidationResult result : exception.getParameterValidationResults()) {
            if (result instanceof ParameterErrors bean) {
                errors.addAll(errorsFrom(bean.getAllErrors()));
            } else {
                MethodParameter parameter = result.getMethodParameter();
                String sourceKey = parameter.hasParameterAnnotation(RequestHeader.class) ? "header" : "parameter";
                result.getResolvableErrors()
                        .forEach(resolvable -> errors.add(error(resolvable, sourceKey, bindingName(parameter))));
            }
        }
        ProblemDetail problem = exception.updateAndGetBody(getMessageSource(), LocaleContextHolder.getLocale());
        problem.setProperty(ERRORS_PROPERTY, errors);
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    // All handled exceptions reach createResponseEntity with their body finalized — built-in MVC ones are
    // still null in handleExceptionInternal — so this is the one place the uniform code can be stamped.
    @Override
    protected ResponseEntity<Object> createResponseEntity(
            @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        if (body instanceof ProblemDetail problem) {
            var properties = problem.getProperties();
            if (properties == null || !properties.containsKey(CODE_PROPERTY)) {
                problem.setProperty(CODE_PROPERTY, StatusErrorCode.forStatus(statusCode));
            }
        }
        return super.createResponseEntity(body, headers, statusCode, request);
    }

    private static HttpStatus httpStatusFor(ErrorCategory category) {
        return switch (category) {
            case INVALID_ARGUMENT, FAILED_PRECONDITION -> HttpStatus.BAD_REQUEST;
            case UNAUTHENTICATED -> HttpStatus.UNAUTHORIZED;
            case PERMISSION_DENIED -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case RESOURCE_EXHAUSTED -> HttpStatus.TOO_MANY_REQUESTS;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case INTERNAL -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private @Nullable String resolveDetail(String code, @Nullable String fallback) {
        MessageSource messageSource = getMessageSource();
        return messageSource != null
                ? messageSource.getMessage("problemDetail." + code, null, fallback, LocaleContextHolder.getLocale())
                : fallback;
    }

    private String resolveMessage(MessageSourceResolvable resolvable) {
        MessageSource messageSource = getMessageSource();
        if (messageSource != null) {
            try {
                return messageSource.getMessage(resolvable, LocaleContextHolder.getLocale());
            } catch (NoSuchMessageException ignored) {
                // unresolved code with no default on the resolvable — fall through to its own default
            }
        }
        String defaultMessage = resolvable.getDefaultMessage();
        return defaultMessage != null ? defaultMessage : "";
    }

    // Spring separates properties with '.' and wraps an index or map key in '[' ']'. Everything between
    // the brackets is taken literally, so a key may hold '.', '/' or '~' - but not ']', which closes it.
    private static String pointer(String field) {
        StringBuilder pointer = new StringBuilder();
        StringBuilder token = new StringBuilder();
        boolean insideKey = false;
        for (int position = 0; position < field.length(); position++) {
            char character = field.charAt(position);
            if (insideKey && character == ']') {
                insideKey = false;
                // Unguarded unlike the branch below: attrs[] is the member named "", a legal empty token.
                flushToken(pointer, token);
            } else if (!insideKey && (character == '.' || character == '[')) {
                insideKey = character == '[';
                if (!token.isEmpty()) {
                    flushToken(pointer, token);
                }
            } else {
                token.append(character);
            }
        }
        if (!token.isEmpty()) {
            flushToken(pointer, token);
        }
        return pointer.toString();
    }

    // Empties the token. RFC 6901 section 3 escapes in this order: '/' first would re-escape its own '~'.
    private static void flushToken(StringBuilder pointer, StringBuilder token) {
        pointer.append('/').append(token.toString().replace("~", "~0").replace("/", "~1"));
        token.setLength(0);
    }

    private static String bindingName(MethodParameter parameter) {
        RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
        if (header != null && !header.value().isEmpty()) {
            return header.value();
        }
        RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
        if (requestParam != null && !requestParam.value().isEmpty()) {
            return requestParam.value();
        }
        PathVariable pathVariable = parameter.getParameterAnnotation(PathVariable.class);
        if (pathVariable != null && !pathVariable.value().isEmpty()) {
            return pathVariable.value();
        }
        return Objects.requireNonNullElse(parameter.getParameterName(), "");
    }

    private List<Map<String, Object>> errorsFrom(List<ObjectError> objectErrors) {
        return objectErrors.stream().map(this::error).toList();
    }

    private Map<String, Object> error(ObjectError objectError) {
        return objectError instanceof FieldError fieldError
                ? error(fieldError, "pointer", pointer(fieldError.getField()))
                : Map.of("detail", resolveMessage(objectError));
    }

    private Map<String, Object> error(MessageSourceResolvable resolvable, String sourceKey, String sourceValue) {
        return Map.of("detail", resolveMessage(resolvable), "source", Map.of(sourceKey, sourceValue));
    }
}
