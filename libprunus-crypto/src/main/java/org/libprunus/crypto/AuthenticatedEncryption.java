package org.libprunus.crypto;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class AuthenticatedEncryption {
    private static final String TRANSFORMATION = "AES_256/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private AuthenticatedEncryption() {}

    public static final class AuthenticatedCiphertext {
        private final byte[] bytes;

        private AuthenticatedCiphertext(byte[] bytes) {
            this.bytes = bytes;
        }

        public static AuthenticatedCiphertext copyOf(byte[] encoded) {
            return new AuthenticatedCiphertext(encoded.clone());
        }

        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public sealed interface DecryptionResult permits Plaintext, AuthenticationFailure {}

    public static final class Plaintext implements DecryptionResult {
        private final byte[] bytes;

        private Plaintext(byte[] bytes) {
            this.bytes = bytes;
        }

        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public enum AuthenticationFailure implements DecryptionResult {
        INSTANCE
    }

    /** The caller reserves a use of this key across all its instances before encrypting. */
    public static AuthenticatedCiphertext encrypt(SecretKey key, byte[] plaintext) throws GeneralSecurityException {
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BYTES * Byte.SIZE, iv));
        byte[] output = new byte[Math.addExact(IV_BYTES + TAG_BYTES, plaintext.length)];
        System.arraycopy(iv, 0, output, 0, IV_BYTES);
        cipher.doFinal(plaintext, 0, plaintext.length, output, IV_BYTES);
        return new AuthenticatedCiphertext(output);
    }

    public static DecryptionResult decrypt(SecretKey key, AuthenticatedCiphertext ciphertext)
            throws GeneralSecurityException {
        byte[] bytes = ciphertext.bytes;
        if (bytes.length < IV_BYTES + TAG_BYTES) {
            return AuthenticationFailure.INSTANCE;
        }
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BYTES * Byte.SIZE, bytes, 0, IV_BYTES));
        try {
            return new Plaintext(cipher.doFinal(bytes, IV_BYTES, bytes.length - IV_BYTES));
        } catch (AEADBadTagException invalid) {
            return AuthenticationFailure.INSTANCE;
        }
    }
}
