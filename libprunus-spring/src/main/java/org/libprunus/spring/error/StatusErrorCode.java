package org.libprunus.spring.error;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/** Derives a stable code from the HTTP status when a response has no explicit error code. */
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
