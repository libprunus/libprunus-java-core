package org.libprunus.core.error;

/**
 * Stable, transport-decoupled error identity. {@code code()} is the machine-readable identifier.
 * {@code category()} drives the per-outlet status mapping.
 */
public interface ErrorCode {

    String code();

    ErrorCategory category();
}
