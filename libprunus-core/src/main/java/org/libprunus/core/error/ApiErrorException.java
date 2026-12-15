package org.libprunus.core.error;

import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;

/**
 * The message must be safe to expose to clients alongside the stable {@link ErrorCode}.
 * Internal diagnostics belong in the cause, which is never returned to the caller.
 */
public class ApiErrorException extends RuntimeException {

    private final ErrorCode errorCode;

    public ApiErrorException(ErrorCode errorCode, String safeMessage) {
        this(errorCode, safeMessage, null);
    }

    public ApiErrorException(ErrorCode errorCode, String safeMessage, @Nullable Throwable cause) {
        super(safeMessage, cause);
        this.errorCode = errorCode;
    }

    @NotApi
    public ErrorCode errorCode() {
        return errorCode;
    }
}
