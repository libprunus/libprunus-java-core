package org.libprunus.ai.outcome;

public enum RetryAfterKind {
    VALID,
    MISSING,
    INVALID,
    TOO_LARGE;

    static RetryAfterKind from(RetryAfter delay) {
        return switch (delay) {
            case RetryAfter.Valid ignored -> VALID;
            case RetryAfter.Missing ignored -> MISSING;
            case RetryAfter.Invalid ignored -> INVALID;
            case RetryAfter.TooLarge ignored -> TOO_LARGE;
        };
    }
}
