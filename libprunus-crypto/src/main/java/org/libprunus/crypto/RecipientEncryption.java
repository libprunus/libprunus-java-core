package org.libprunus.crypto;

import java.security.PublicKey;

public final class RecipientEncryption {
    private RecipientEncryption() {}

    public record RecipientKey(PublicKey key) {
        @Override
        public String toString() {
            return "RecipientKey[redacted]";
        }
    }

    public record EncryptionContext(byte[] bytes) {
        public EncryptionContext {
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public enum KeyEstablishmentResult {
        PROTOCOL_NOT_DEFINED
    }

    /** Key establishment is refused until a dedicated recipient encryption protocol is defined. */
    public static KeyEstablishmentResult establish(RecipientKey recipient, EncryptionContext context) {
        return KeyEstablishmentResult.PROTOCOL_NOT_DEFINED;
    }
}
