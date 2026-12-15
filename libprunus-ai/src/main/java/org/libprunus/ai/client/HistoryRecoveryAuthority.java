package org.libprunus.ai.client;

import org.libprunus.core.bytes.Bytes;

@FunctionalInterface
public interface HistoryRecoveryAuthority {

    /** Confirms exact issuer provenance and current authorization for this history or pending turn. */
    boolean verified(Bytes snapshot);
}
