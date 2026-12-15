package org.libprunus.spring.error;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

/** Rethrow security exceptions before the catch-all advice so the filter chain decides the response. */
@Order(Ordered.LOWEST_PRECEDENCE - 10)
@ControllerAdvice
public class SecurityHandOffAdvice {
    public SecurityHandOffAdvice() {}

    @ExceptionHandler({AccessDeniedException.class, AuthenticationCredentialsNotFoundException.class})
    public void handOffToFilterChain(RuntimeException exception) {
        // Rethrow the very object caught: a wrapper would log a WARN per denial. The resolver never
        // reselects a handler afterwards, so ApiErrorHandler's catch-all stays out of the way.
        throw exception;
    }
}
