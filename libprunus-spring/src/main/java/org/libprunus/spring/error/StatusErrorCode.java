package org.libprunus.spring.error;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * Derives the stable {@code code} for a response that carries no explicit {@link
 * org.libprunus.core.error.ErrorCode}: the HTTP status reason name (e.g. {@code NOT_FOUND}), or the
 * raw numeric status when Spring does not recognise it.
 */
final class StatusErrorCode {

    /** Response property key under which the stable error {@code code} is written. */
    static final String PROPERTY = "code";

    private StatusErrorCode() {}

    static String forStatus(HttpStatusCode statusCode) {
        return forStatus(statusCode.value());
    }

    static String forStatus(int statusCode) {
        HttpStatus resolved = HttpStatus.resolve(statusCode);
        return resolved != null ? resolved.name() : Integer.toString(statusCode);
    }
}
