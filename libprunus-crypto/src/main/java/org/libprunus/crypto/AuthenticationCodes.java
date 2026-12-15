package org.libprunus.crypto;

import java.security.GeneralSecurityException;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

public final class AuthenticationCodes {
    private AuthenticationCodes() {}

    public enum MacAlgorithm {
        HMAC_SHA_384("HmacSHA384"),
        HMAC_SHA_512("HmacSHA512");

        private final String algorithm;

        MacAlgorithm(String algorithm) {
            this.algorithm = algorithm;
        }
    }

    public static final class AuthenticationCode {
        private final byte[] bytes;

        private AuthenticationCode(byte[] bytes) {
            this.bytes = bytes;
        }

        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public static AuthenticationCode compute(MacAlgorithm algorithm, SecretKey key, byte[] message)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance(algorithm.algorithm);
        mac.init(key);
        return new AuthenticationCode(mac.doFinal(message));
    }
}
