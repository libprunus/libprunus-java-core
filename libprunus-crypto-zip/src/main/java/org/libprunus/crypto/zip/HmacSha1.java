package org.libprunus.crypto.zip;

import java.security.DigestException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/** HMAC-SHA1 over a plain digest, so that {@link #close()} can wipe the key pads that the JDK's Mac keeps. */
final class HmacSha1 implements AutoCloseable {
    static final int DIGEST_BYTES = 20;

    private static final int BLOCK_BYTES = 64;
    private static final byte INNER_PAD = 0x36;
    private static final byte OUTER_PAD = 0x5c;

    private final MessageDigest digest = newDigest();
    private final byte[] innerPad = new byte[BLOCK_BYTES];
    private final byte[] outerPad = new byte[BLOCK_BYTES];

    HmacSha1(byte[] key, int offset, int length) {
        Arrays.fill(innerPad, INNER_PAD);
        Arrays.fill(outerPad, OUTER_PAD);
        if (length > BLOCK_BYTES) {
            // RFC 2104: a key longer than the block is replaced by its digest.
            byte[] hashedKey = new byte[DIGEST_BYTES];
            try {
                digest.update(key, offset, length);
                digestInto(hashedKey, 0);
                xorIntoPads(hashedKey, 0, DIGEST_BYTES);
            } finally {
                Arrays.fill(hashedKey, (byte) 0);
            }
        } else {
            xorIntoPads(key, offset, length);
        }
        digest.update(innerPad);
    }

    void update(byte[] bytes, int offset, int length) {
        digest.update(bytes, offset, length);
    }

    /** Writes the code of everything updated so far and starts over with the same key. */
    void finish(byte[] output, int offset) {
        digestInto(output, offset);
        digest.update(outerPad);
        digest.update(output, offset, DIGEST_BYTES);
        digestInto(output, offset);
        digest.update(innerPad);
    }

    @Override
    public void close() {
        Arrays.fill(innerPad, (byte) 0);
        Arrays.fill(outerPad, (byte) 0);
        digest.reset();
    }

    private void xorIntoPads(byte[] key, int offset, int length) {
        for (int index = 0; index < length; index++) {
            innerPad[index] ^= key[offset + index];
            outerPad[index] ^= key[offset + index];
        }
    }

    private void digestInto(byte[] output, int offset) {
        try {
            digest.digest(output, offset, DIGEST_BYTES);
        } catch (DigestException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
