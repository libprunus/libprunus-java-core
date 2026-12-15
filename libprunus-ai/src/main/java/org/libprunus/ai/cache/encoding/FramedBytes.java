package org.libprunus.ai.cache.encoding;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.SHA256_BYTES;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;
import org.libprunus.core.text.Utf8;

public final class FramedBytes {

    public static final Bytes EMPTY = Bytes.copyOf(new byte[0]);

    private final byte[] lengthPrefix = new byte[Long.BYTES];
    private final ByteBuffer lengthWriter = ByteBuffer.wrap(lengthPrefix);

    public static Bytes encode(Bytes... fields) {
        long size = 0;
        for (Bytes field : fields) {
            size += sizeOf(field);
        }
        if (size > Bytes.MAXIMUM_SIZE) {
            throw DEFAULT.invalid(RefusalRule.LIMIT_EXCEEDED, "framed bytes", "Framed bytes exceed the byte limit");
        }
        BytesBuilder encoded = BytesBuilder.withCapacityHint((int) size, (int) size);
        FramedBytes framing = new FramedBytes();
        for (Bytes field : fields) {
            encoded.append(framing.encodeLength(field.size()), 0, Long.BYTES);
            encoded.append(field.asReadOnlyBuffer());
        }
        return encoded.seal();
    }

    public void append(MessageDigest digest, Bytes field) {
        appendNested(digest, field.size());
        digest.update(field.asReadOnlyBuffer());
    }

    public void appendNested(MessageDigest digest, long size) {
        digest.update(encodeLength(size));
    }

    public static long sizeOf(Bytes field) {
        return Long.BYTES + (long) field.size();
    }

    public static Bytes utf8(String text) {
        if (text.length() > Bytes.MAXIMUM_SIZE) {
            throw DEFAULT.invalid(RefusalRule.LIMIT_EXCEEDED, "framed text", "Framed text exceeds the byte limit");
        }
        var refusal = Utf8.checkWithin(text, Bytes.MAXIMUM_SIZE);
        if (refusal != null) {
            throw DEFAULT.invalid(
                    RefusalRule.fromUtf8(refusal),
                    "framed text",
                    switch (refusal) {
                        case MALFORMED_UTF16 -> "Framed text contains an unpaired surrogate";
                        case BYTE_LIMIT_EXCEEDED -> "Framed text exceeds the byte limit";
                    });
        }
        return Bytes.copyOf(text.getBytes(StandardCharsets.UTF_8));
    }

    public static Bytes unsignedInt(int value) {
        return Bytes.copyOf(ByteBuffer.allocate(Integer.BYTES).putInt(value).array());
    }

    public static Bytes unsignedLong(long value) {
        return Bytes.copyOf(ByteBuffer.allocate(Long.BYTES).putLong(value).array());
    }

    public static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    private static final String CACHE_DIGEST_WIDTH = "Cache digest must be " + SHA256_BYTES + " bytes";

    public static Bytes requireSha256(Bytes bytes, String subject) {
        DEFAULT.requireSha256(require(bytes, subject, DEFAULT), subject, CACHE_DIGEST_WIDTH);
        return bytes;
    }

    private byte[] encodeLength(long size) {
        lengthWriter.putLong(0, size);
        return lengthPrefix;
    }
}
