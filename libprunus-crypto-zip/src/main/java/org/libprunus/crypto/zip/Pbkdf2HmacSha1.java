package org.libprunus.crypto.zip;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** PBKDF2 with HMAC-SHA1 (RFC 8018) that wipes every key-derived intermediate it holds. */
final class Pbkdf2HmacSha1 {
    private static final int BLOCK_INDEX_BYTES = 4;

    private Pbkdf2HmacSha1() {}

    static void derive(HmacSha1 hmac, byte[] salt, int iterations, byte[] output) {
        byte[] block = new byte[HmacSha1.DIGEST_BYTES];
        byte[] accumulator = new byte[HmacSha1.DIGEST_BYTES];
        byte[] blockIndex = new byte[BLOCK_INDEX_BYTES];
        try {
            int produced = 0;
            for (int index = 1; produced < output.length; index++) {
                ByteBuffer.wrap(blockIndex).putInt(index);
                hmac.update(salt, 0, salt.length);
                hmac.update(blockIndex, 0, BLOCK_INDEX_BYTES);
                hmac.finish(block, 0);
                System.arraycopy(block, 0, accumulator, 0, HmacSha1.DIGEST_BYTES);
                for (int round = 1; round < iterations; round++) {
                    hmac.update(block, 0, HmacSha1.DIGEST_BYTES);
                    hmac.finish(block, 0);
                    for (int position = 0; position < HmacSha1.DIGEST_BYTES; position++) {
                        accumulator[position] ^= block[position];
                    }
                }
                int copied = Math.min(HmacSha1.DIGEST_BYTES, output.length - produced);
                System.arraycopy(accumulator, 0, output, produced, copied);
                produced += copied;
            }
        } finally {
            Arrays.fill(block, (byte) 0);
            Arrays.fill(accumulator, (byte) 0);
        }
    }
}
