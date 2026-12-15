package org.libprunus.ai.batch;

import static org.libprunus.ai.batch.BatchSnapshotCodec.malformed;

import java.util.Arrays;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.schema.Strictness;

/** Persisted byte values of the snapshot and manifest digest; a value never changes once published. */
final class BatchSnapshotTags {

    static final int TAG_BYTES = 1;

    private BatchSnapshotTags() {}

    interface Tagged {
        int tag();
    }

    private static <E extends Enum<E> & Tagged> E[] inverse(E[] constants) {
        int maximum = 0;
        for (E constant : constants) {
            maximum = Math.max(maximum, constant.tag());
        }
        E[] indexed = Arrays.copyOf(constants, maximum + 1);
        Arrays.fill(indexed, null);
        for (E constant : constants) {
            if (indexed[constant.tag()] != null) {
                throw new IllegalStateException("Snapshot tag values must be unique");
            }
            indexed[constant.tag()] = constant;
        }
        return indexed;
    }

    private static <E extends Tagged> E decode(E[] inverse, int tag) {
        E constant = tag >= 0 && tag < inverse.length ? inverse[tag] : null;
        if (constant == null) {
            throw malformed();
        }
        return constant;
    }

    enum FormatTag implements Tagged {
        TEXT(1),
        JSON_OBJECT(2),
        JSON_TEXT(3),
        JSON_SCHEMA(4);

        private static final FormatTag[] INVERSE = inverse(values());
        private final int tag;

        FormatTag(int tag) {
            this.tag = tag;
        }

        @Override
        public int tag() {
            return tag;
        }

        static FormatTag of(AnswerFormat format) {
            return switch (format) {
                case AnswerFormat.Text ignored -> TEXT;
                case AnswerFormat.JsonObject ignored -> JSON_OBJECT;
                case AnswerFormat.JsonText ignored -> JSON_TEXT;
                case AnswerFormat.JsonSchema ignored -> JSON_SCHEMA;
            };
        }

        static FormatTag fromTag(int tag) {
            return decode(INVERSE, tag);
        }
    }

    enum StrictnessTag implements Tagged {
        RELAXED(1, Strictness.RELAXED),
        STRICT(2, Strictness.STRICT);

        private static final StrictnessTag[] INVERSE = inverse(values());
        private final int tag;
        private final Strictness strictness;

        StrictnessTag(int tag, Strictness strictness) {
            this.tag = tag;
            this.strictness = strictness;
        }

        @Override
        public int tag() {
            return tag;
        }

        Strictness strictness() {
            return strictness;
        }

        static StrictnessTag of(Strictness strictness) {
            return switch (strictness) {
                case RELAXED -> RELAXED;
                case STRICT -> STRICT;
            };
        }

        static StrictnessTag fromTag(int tag) {
            return decode(INVERSE, tag);
        }
    }

    enum StageKindTag implements Tagged {
        UPLOAD(1, BatchStageKind.UPLOAD),
        FILE_CREATION(2, BatchStageKind.FILE_CREATION);

        private static final StageKindTag[] INVERSE = inverse(values());
        private final int tag;
        private final BatchStageKind kind;

        StageKindTag(int tag, BatchStageKind kind) {
            this.tag = tag;
            this.kind = kind;
        }

        @Override
        public int tag() {
            return tag;
        }

        BatchStageKind kind() {
            return kind;
        }

        static StageKindTag of(BatchStageKind kind) {
            return switch (kind) {
                case UPLOAD -> UPLOAD;
                case FILE_CREATION -> FILE_CREATION;
            };
        }

        static StageKindTag fromTag(int tag) {
            return decode(INVERSE, tag);
        }
    }

    enum ObjectKindTag implements Tagged {
        INPUT(1, BatchObjectKind.INPUT),
        RESULT(2, BatchObjectKind.RESULT),
        ERROR(3, BatchObjectKind.ERROR),
        CONTAINER(4, BatchObjectKind.CONTAINER);

        private static final ObjectKindTag[] INVERSE = inverse(values());
        private final int tag;
        private final BatchObjectKind kind;

        ObjectKindTag(int tag, BatchObjectKind kind) {
            this.tag = tag;
            this.kind = kind;
        }

        @Override
        public int tag() {
            return tag;
        }

        BatchObjectKind kind() {
            return kind;
        }

        static ObjectKindTag of(BatchObjectKind kind) {
            return switch (kind) {
                case INPUT -> INPUT;
                case RESULT -> RESULT;
                case ERROR -> ERROR;
                case CONTAINER -> CONTAINER;
            };
        }

        static ObjectKindTag fromTag(int tag) {
            return decode(INVERSE, tag);
        }
    }

    enum LocatorTag implements Tagged {
        VERSIONED(1),
        IMMUTABLE(2);

        private static final LocatorTag[] INVERSE = inverse(values());
        private final int tag;

        LocatorTag(int tag) {
            this.tag = tag;
        }

        @Override
        public int tag() {
            return tag;
        }

        static LocatorTag of(ObjectLocator locator) {
            return switch (locator) {
                case ObjectLocator.Versioned ignored -> VERSIONED;
                case ObjectLocator.Immutable ignored -> IMMUTABLE;
            };
        }

        static LocatorTag fromTag(int tag) {
            return decode(INVERSE, tag);
        }
    }

    enum PresenceTag implements Tagged {
        ABSENT(0),
        PRESENT(1);

        private static final PresenceTag[] INVERSE = inverse(values());
        private final int tag;

        PresenceTag(int tag) {
            this.tag = tag;
        }

        @Override
        public int tag() {
            return tag;
        }

        static PresenceTag of(boolean present) {
            return present ? PRESENT : ABSENT;
        }

        static PresenceTag fromTag(int tag) {
            return decode(INVERSE, tag);
        }
    }
}
