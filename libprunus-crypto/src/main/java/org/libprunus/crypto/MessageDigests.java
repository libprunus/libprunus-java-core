package org.libprunus.crypto;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class MessageDigests {
    private MessageDigests() {}

    public enum DigestAlgorithm {
        SHA_384("SHA-384"),
        SHA_512("SHA-512");

        private final String algorithm;

        DigestAlgorithm(String algorithm) {
            this.algorithm = algorithm;
        }
    }

    public static final class DigestResult {
        private final byte[] bytes;

        private DigestResult(byte[] bytes) {
            this.bytes = bytes;
        }

        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public static DigestResult digest(DigestAlgorithm algorithm, byte[] message) throws NoSuchAlgorithmException {
        return new DigestResult(MessageDigest.getInstance(algorithm.algorithm).digest(message));
    }
}
