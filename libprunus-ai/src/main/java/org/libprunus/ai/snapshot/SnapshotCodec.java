package org.libprunus.ai.snapshot;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.identity.DescriptorId;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.ModelKey;
import org.libprunus.ai.identity.ModelRevision;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;
import org.libprunus.core.text.Utf8;

public final class SnapshotCodec {

    public static final int HEADER_BYTES = Integer.BYTES * 2 + Short.BYTES + Byte.BYTES;
    private static final BoundRefusal BYTE_LIMIT = BoundRefusal.byteLength(DEFAULT);

    private SnapshotCodec() {}

    public static IllegalArgumentException exceeded(String subject) {
        return BYTE_LIMIT.exceeded(subject);
    }

    public static IllegalArgumentException malformed(String subject) {
        return new IllegalArgumentException(
                Character.toUpperCase(subject.charAt(0)) + subject.substring(1) + " is malformed");
    }

    public static Bytes envelope(EnvelopeFormat format, byte tag, Bytes payload, int maximum) {
        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES);
        header.putInt(format.magic())
                .putShort(format.version())
                .put(tag)
                .putInt(payload.size())
                .flip();
        var envelope = BytesBuilder.withCapacityHint(HEADER_BYTES + payload.size(), maximum);
        envelope.append(header);
        envelope.append(payload.asReadOnlyBuffer());
        return envelope.seal();
    }

    public static Optional<Envelope> open(Bytes snapshot, EnvelopeFormat format) {
        ByteBuffer bytes = snapshot.asReadOnlyBuffer();
        if (bytes.remaining() < HEADER_BYTES || bytes.getInt() != format.magic()) {
            return Optional.empty();
        }
        int version = Short.toUnsignedInt(bytes.getShort());
        byte tag = bytes.get();
        if (Integer.toUnsignedLong(bytes.getInt()) != bytes.remaining()) {
            return Optional.empty();
        }
        return Optional.of(new Envelope(version, tag, bytes));
    }

    public record EnvelopeFormat(int magic, short version) {}

    public record Envelope(int version, byte tag, ByteBuffer payload) {}

    public static class Output {
        protected final int maximum;
        protected final BytesBuilder builder;
        protected final ByteBuffer scratch = ByteBuffer.allocate(Long.BYTES);
        private final String subject;

        public Output(int maximum, String subject) {
            this.maximum = maximum;
            this.subject = subject;
            builder = BytesBuilder.withCapacityHint(Math.min(maximum, 512), maximum);
        }

        protected final void ensure(int bytes) {
            if (bytes > maximum - builder.size()) {
                throw exceeded(subject);
            }
        }

        public final void integer(int value) {
            ensure(Integer.BYTES);
            builder.append(scratch.clear().putInt(value).flip());
        }

        public final void bytes(Bytes value) {
            ensure(value.size());
            builder.append(value.asReadOnlyBuffer());
        }

        public final void blob(Bytes value) {
            integer(value.size());
            bytes(value);
        }

        public final void text(String value) {
            switch (builder.appendLengthPrefixedUtf8(value)) {
                case Utf8.Complete.INSTANCE -> {}
                case Utf8.Refused.MALFORMED_UTF16 ->
                    throw DEFAULT.invalid(
                            RefusalRule.UNPAIRED_SURROGATE, subject, "Snapshot text contains an unpaired surrogate");
                case Utf8.Refused.BYTE_LIMIT_EXCEEDED -> throw exceeded(subject);
            }
        }

        public final void model(ModelIdentity model) {
            text(model.key().text());
            text(model.revision().text());
            text(model.descriptor().text());
        }

        public final Bytes seal() {
            return builder.seal();
        }
    }

    public static class Input {
        protected final ByteBuffer bytes;
        protected final ConstructionBounds bounds;
        private final String subject;

        public Input(ByteBuffer bytes, ConstructionBounds bounds, String subject) {
            this.bytes = bytes;
            this.bounds = bounds;
            this.subject = subject;
        }

        public final int remaining() {
            return bytes.remaining();
        }

        public final int count() {
            int value = bytes.getInt();
            if (value < 0) {
                throw malformed(subject);
            }
            return value;
        }

        private ByteBuffer span(int size) {
            if (size > bytes.remaining()) {
                throw malformed(subject);
            }
            ByteBuffer field = bytes.slice(bytes.position(), size);
            bytes.position(bytes.position() + size);
            return field;
        }

        protected final Bytes copy(int size) {
            var field = span(size);
            var copied = BytesBuilder.withCapacityHint(size, Math.max(size, 1));
            copied.append(field);
            return copied.seal();
        }

        public final Bytes blob() {
            return copy(count());
        }

        public String text() {
            int size = count();
            if (size > bounds.identifierLength() * 4L) {
                throw malformed(subject);
            }
            try {
                return StandardCharsets.UTF_8.newDecoder().decode(span(size)).toString();
            } catch (CharacterCodingException failure) {
                throw malformed(subject);
            }
        }

        public final ModelIdentity model() {
            return new ModelIdentity(
                    new ModelKey(text(), bounds), new ModelRevision(text(), bounds), new DescriptorId(text(), bounds));
        }
    }
}
