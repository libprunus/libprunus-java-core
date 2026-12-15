package org.libprunus.crypto.zip;

import static org.libprunus.crypto.zip.ZipWriteRefusal.Operation.ADD;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import org.libprunus.core.text.Utf8;

final class AesEntryEncryption implements EntryEncryption {
    static final String WELL_FORMED_PASSWORD_MESSAGE = "A zip password must be well-formed Unicode";

    private static final int VERSION_NEEDED = 51;
    private static final int METHOD = 99;

    private static final int EXTRA_TAG = 0x9901;
    private static final int EXTRA_DATA_BYTES = 7;
    private static final int VENDOR_VERSION_AE2 = 0x0002;
    private static final byte[] VENDOR_ID = {'A', 'E'};
    private static final byte STRENGTH_AES_256 = 3;
    private static final int EXTRA_BYTES = ZipRecords.EXTRA_HEADER_BYTES + EXTRA_DATA_BYTES;
    private static final byte[] EXTRA_FIELD = ByteBuffer.allocate(EXTRA_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putShort((short) EXTRA_TAG)
            .putShort((short) EXTRA_DATA_BYTES)
            .putShort((short) VENDOR_VERSION_AE2)
            .put(VENDOR_ID)
            .put(STRENGTH_AES_256)
            .putShort((short) ZipRecords.METHOD_DEFLATED)
            .array();

    private static final int SALT_BYTES = 16;
    private static final int KEY_BYTES = 32;
    private static final int VERIFIER_BYTES = 2;
    private static final int DERIVED_BYTES = 2 * KEY_BYTES + VERIFIER_BYTES;
    private static final int PBKDF2_ITERATIONS = 1000;
    private static final int AUTHENTICATION_CODE_BYTES = 10;
    private static final int MAXIMUM_UTF8_BYTES_PER_CHAR = Utf8.width(Character.MAX_VALUE);
    private static final int MAXIMUM_ARRAY_LENGTH = Integer.MAX_VALUE - 8;

    private static final int CIPHER_BLOCK_BYTES = 16;
    private static final int KEYSTREAM_BLOCKS = 64;
    private static final int KEYSTREAM_BYTES = KEYSTREAM_BLOCKS * CIPHER_BLOCK_BYTES;

    // The WinZip counter block is little-endian; the JDK's AES/CTR is big-endian and cannot produce it.
    private static final VarHandle LITTLE_ENDIAN_LONG =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

    private final byte[] prefix = new byte[SALT_BYTES + VERIFIER_BYTES];
    private final Cipher cipher;
    private final HmacSha1 authentication;
    private final byte[] counterBlocks = new byte[KEYSTREAM_BYTES];
    private final byte[] keystream = new byte[KEYSTREAM_BYTES];
    private final byte[] authenticationCode = new byte[HmacSha1.DIGEST_BYTES];
    private long counter;
    private int keystreamPosition = KEYSTREAM_BYTES;

    private AesEntryEncryption(byte[] salt, byte[] derived) {
        System.arraycopy(salt, 0, prefix, 0, SALT_BYTES);
        System.arraycopy(derived, 2 * KEY_BYTES, prefix, SALT_BYTES, VERIFIER_BYTES);
        cipher = newCipher(derived);
        authentication = new HmacSha1(derived, KEY_BYTES, KEY_BYTES);
    }

    static AesEntryEncryption start(char[] password, SecureRandom random) {
        byte[] passwordBytes = new byte[passwordByteCapacity(password.length)];
        byte[] derived = new byte[DERIVED_BYTES];
        try {
            int passwordLength = encodeValidatedPasswordUtf8(password, passwordBytes);
            byte[] salt = new byte[SALT_BYTES];
            random.nextBytes(salt);
            try (HmacSha1 hmac = new HmacSha1(passwordBytes, 0, passwordLength)) {
                Pbkdf2HmacSha1.derive(hmac, salt, PBKDF2_ITERATIONS, derived);
            }
            return new AesEntryEncryption(salt, derived);
        } finally {
            Arrays.fill(passwordBytes, (byte) 0);
            Arrays.fill(derived, (byte) 0);
        }
    }

    @Override
    public int versionNeeded() {
        return VERSION_NEEDED;
    }

    @Override
    public int method() {
        return METHOD;
    }

    @Override
    public byte[] extraField() {
        return EXTRA_FIELD;
    }

    @Override
    public boolean storesCrc() {
        return false;
    }

    @Override
    public void writePrefix(ZipRecords sink) throws IOException {
        sink.write(prefix, 0, prefix.length);
    }

    @Override
    public void encrypt(byte[] data, int offset, int length) {
        int done = 0;
        while (done < length) {
            if (keystreamPosition == KEYSTREAM_BYTES) {
                refillKeystream();
            }
            int chunk = Math.min(length - done, KEYSTREAM_BYTES - keystreamPosition);
            for (int index = 0; index < chunk; index++) {
                data[offset + done + index] ^= keystream[keystreamPosition + index];
            }
            keystreamPosition += chunk;
            done += chunk;
        }
        authentication.update(data, offset, length);
    }

    @Override
    public void writeSuffix(ZipRecords sink) throws IOException {
        authentication.finish(authenticationCode, 0);
        sink.write(authenticationCode, 0, AUTHENTICATION_CODE_BYTES);
    }

    @Override
    public void close() {
        Arrays.fill(counterBlocks, (byte) 0);
        Arrays.fill(keystream, (byte) 0);
        counter = 0;
        authentication.close();
    }

    private void refillKeystream() {
        for (int block = 0; block < KEYSTREAM_BLOCKS; block++) {
            counter++;
            LITTLE_ENDIAN_LONG.set(counterBlocks, block * CIPHER_BLOCK_BYTES, counter);
        }
        try {
            cipher.doFinal(counterBlocks, 0, KEYSTREAM_BYTES, keystream, 0);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        keystreamPosition = 0;
    }

    private static int passwordByteCapacity(int characterCount) {
        if (characterCount > MAXIMUM_ARRAY_LENGTH / MAXIMUM_UTF8_BYTES_PER_CHAR) {
            throw ZipWriteRefusal.AES_PASSWORD_UTF8_CAPACITY.exception(
                    ADD, "The UTF-8 password buffer exceeds the Java array length bound");
        }
        return characterCount * MAXIMUM_UTF8_BYTES_PER_CHAR;
    }

    private static int encodeValidatedPasswordUtf8(char[] password, byte[] destination) {
        ByteBuffer encoded = ByteBuffer.wrap(destination);
        CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder();
        if (!encoder.encode(CharBuffer.wrap(password), encoded, true).isUnderflow()
                || !encoder.flush(encoded).isUnderflow()) {
            throw ZipWriteRefusal.AES_PASSWORD_UNICODE.exception(ADD, WELL_FORMED_PASSWORD_MESSAGE);
        }
        return encoded.position();
    }

    private static Cipher newCipher(byte[] derived) {
        try {
            Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(derived, 0, KEY_BYTES, "AES"));
            return cipher;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
