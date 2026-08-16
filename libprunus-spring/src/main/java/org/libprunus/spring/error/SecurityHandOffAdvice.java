package org.libprunus.spring.error;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * Hands a security exception that surfaces inside the dispatcher back to the filter chain, instead of
 * letting {@link ApiErrorHandler}'s {@code Exception} catch-all render it as a generic 500: method
 * security's {@code AuthorizationDeniedException}, an {@link AccessDeniedException} your own code
 * throws, and {@link AuthenticationCredentialsNotFoundException} when the context holds no
 * authentication at all. The response is then Spring Security's decision — a bare 403 or a bearer-token
 * error from an {@code AccessDeniedHandler}, a challenge from an {@code AuthenticationEntryPoint} —
 * neither of which an advice can reach. Ordered just ahead of {@link ApiErrorHandler}'s
 * {@code LOWEST_PRECEDENCE} so its catch-all never wins.
 */
@Order(Ordered.LOWEST_PRECEDENCE - 10)
@ControllerAdvice
public class SecurityHandOffAdvice {

    @ExceptionHandler({AccessDeniedException.class, AuthenticationCredentialsNotFoundException.class})
    public void handOffToFilterChain(RuntimeException exception) {
        // Rethrow the very object caught: a wrapper would log a WARN per denial. The resolver never
        // reselects a handler afterwards, so ApiErrorHandler's catch-all stays out of the way.
        throw exception;
    }
}
