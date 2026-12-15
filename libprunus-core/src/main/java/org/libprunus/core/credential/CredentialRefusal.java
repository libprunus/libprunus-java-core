package org.libprunus.core.credential;

import org.slf4j.LoggerFactory;

enum CredentialRefusal {
    PURPOSE,
    BINDING,
    FILE_SIZE,
    FILE_ENCODING;

    CredentialSource.CredentialUseResult unavailable() {
        try {
            LoggerFactory.getLogger(CredentialRefusal.class).debug("Credential use refused by rule {}", this);
        } catch (RuntimeException failure) {
            // A logging failure cannot replace a refusal or expose provider details.
        }
        return CredentialSource.CredentialUseResult.UNAVAILABLE;
    }
}
