package org.libprunus.ai.batch;

import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.core.bytes.Bytes;

public interface BatchRecoveryAuthority {

    boolean verified(Bytes snapshot, BatchRecoveryPurpose purpose);

    default boolean verifiedImmutable(ProtocolId protocol, AdapterIdentity adapter, BatchObject original) {
        return false;
    }
}
