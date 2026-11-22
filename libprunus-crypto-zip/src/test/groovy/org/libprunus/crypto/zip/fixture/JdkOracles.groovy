package org.libprunus.crypto.zip.fixture

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

final class JdkOracles {

    private static final int BITS_PER_BYTE = 8

    static byte[] pbkdf2(char[] password, byte[] salt, int iterations, int outputBytes) {
        def spec = new PBEKeySpec(password, salt, iterations, outputBytes * BITS_PER_BYTE)
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
    }

    // SecretKeySpec refuses an empty key; HMAC pads a key with zeros, so one zero byte is the same key.
    static byte[] hmacSha1(byte[] key, byte[] message) {
        def mac = Mac.getInstance("HmacSHA1")
        mac.init(new SecretKeySpec(key.length == 0 ? new byte[1] : key, "HmacSHA1"))
        mac.doFinal(message)
    }

    static byte[] aesEcb(byte[] key, byte[] blocks) {
        def cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"))
        cipher.doFinal(blocks)
    }

    static String hex(byte[] bytes) {
        bytes.encodeHex().toString()
    }

    static String sha256Hex(byte[] bytes) {
        hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }
}
