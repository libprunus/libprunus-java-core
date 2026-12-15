package org.libprunus.ai.construction;

import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.requireText;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.limits.DisplayNameLimits;
import org.libprunus.ai.construction.Validation.Agreement;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum;
import org.libprunus.ai.construction.diagnostic.TextValidation.TextRefusals;
import org.libprunus.ai.credential.limits.PublicationLimits;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.request.limits.InstructionLimits;
import org.libprunus.ai.routing.limits.ProxyLimits;
import org.libprunus.ai.routing.limits.RegionLimits;
import org.libprunus.ai.usage.limits.UsageLexemeLimits;
import org.libprunus.ai.wire.limits.HeaderLimits;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

public final class ConstructionBounds {

    private static final int DEFAULT_ERASURE_EVIDENCE_BYTES = 16_384;
    private static final int DEFAULT_SNAPSHOT_BYTES = 4_194_304;
    private static final int DEFAULT_BATCH_FILE_BYTES = 32 * 1024 * 1024;
    private static final int DEFAULT_CANCELLATION_REGISTRATIONS = 1_024;
    private static final Duration PUBLICATION_CLOSE_TIMEOUT =
            Duration.ofSeconds(PublicationLimits.DEFAULT_CLOSE_SECONDS);

    @NotApi
    public static final int SHA256_BYTES = 32;

    private static final String BOUNDS_SUBJECT = "construction bounds";

    @NotApi
    public static final String BOUNDS_REQUIRED_MESSAGE = Validation.requiredMessage(BOUNDS_SUBJECT, Agreement.PLURAL);

    public static final int MAXIMUM_TEXT_UTF16_UNITS = Bytes.MAXIMUM_SIZE;

    private static final String ITEM_COUNT_MESSAGE = "Collection exceeds the construction item limit";

    @NotApi
    public static final BoundRefusal ITEM_COUNT = itemCountRefusal(DEFAULT);

    @NotApi
    public static final BoundRefusal OUTCOME_ITEM_COUNT = itemCountRefusal(Validation.OUTCOME);

    @NotApi
    public static final BoundRefusal WIRE_ITEM_COUNT = itemCountRefusal(Validation.WIRE);

    private static final BoundRefusal SNAPSHOT_BYTES = BoundRefusal.byteLength(DEFAULT);
    private static final TextRefusals IDENTIFIER_TEXT =
            TextRefusals.identifier(DEFAULT::invalid, "Invalid registered identifier");
    public static final ConstructionBounds PROFILE = builder().build();

    private final int items;
    private final int slotCandidates;
    private final int exclusiveLimits;
    private final int exclusiveEvidenceBytes;
    private final int erasureEvidenceBytes;
    private final int partitionBytes;
    private final int identifierLength;
    private final IdentifierAlphabet identifierAlphabet;
    private final int instructionVersionLength;
    private final int displayNameLength;
    private final int proxyHostLength;
    private final int regionLength;
    private final int headerFieldBytes;
    private final int usageLexemeLength;
    private final int manifestUtf8Bytes;
    private final int batchSnapshotBytes;
    private final int historySnapshotBytes;
    private final int batchSchemaDepth;
    private final int batchFileBytes;
    private final int cancellationRegistrations;
    private final Duration publicationCloseTimeout;

    private ConstructionBounds(Builder builder) {
        DEFAULT.requirePositive(builder.items, "items");
        items = builder.items;
        DEFAULT.requirePositive(builder.slotCandidates, "slot candidates");
        slotCandidates = builder.slotCandidates;
        DEFAULT.requirePositive(builder.exclusiveLimits, "exclusive limits");
        exclusiveLimits = builder.exclusiveLimits;
        DEFAULT.requirePositive(builder.exclusiveEvidenceBytes, "exclusive evidence bytes");
        exclusiveEvidenceBytes = builder.exclusiveEvidenceBytes;
        DEFAULT.requirePositive(builder.erasureEvidenceBytes, "erasure evidence bytes");
        erasureEvidenceBytes = builder.erasureEvidenceBytes;
        DEFAULT.requirePositive(builder.partitionBytes, "partition bytes");
        partitionBytes = builder.partitionBytes;
        DEFAULT.requirePositive(builder.identifierLength, "identifier length");
        identifierLength = builder.identifierLength;
        identifierAlphabet = builder.identifierAlphabet;
        DEFAULT.requirePositive(builder.instructionVersionLength, "instruction version length");
        instructionVersionLength = builder.instructionVersionLength;
        DEFAULT.requirePositive(builder.displayNameLength, "display name length");
        displayNameLength = builder.displayNameLength;
        DEFAULT.requirePositive(builder.proxyHostLength, "proxy host length");
        proxyHostLength = builder.proxyHostLength;
        DEFAULT.requirePositive(builder.regionLength, "region length");
        regionLength = builder.regionLength;
        DEFAULT.requirePositive(builder.headerFieldBytes, "header field bytes");
        headerFieldBytes = builder.headerFieldBytes;
        usageLexemeLength = builder.usageLexemeLength;
        DEFAULT.requirePositive(builder.manifestUtf8Bytes, "manifest utf8 bytes");
        manifestUtf8Bytes = builder.manifestUtf8Bytes;
        DEFAULT.requirePositive(builder.batchSnapshotBytes, "batch snapshot bytes");
        requireLength(builder.batchSnapshotBytes, "batch snapshot bytes", Bytes.MAXIMUM_SIZE, SNAPSHOT_BYTES);
        batchSnapshotBytes = builder.batchSnapshotBytes;
        DEFAULT.requirePositive(builder.historySnapshotBytes, "history snapshot bytes");
        requireLength(builder.historySnapshotBytes, "history snapshot bytes", Bytes.MAXIMUM_SIZE, SNAPSHOT_BYTES);
        historySnapshotBytes = builder.historySnapshotBytes;
        batchSchemaDepth = Math.min(builder.batchSchemaDepth, items);
        DEFAULT.requirePositive(builder.batchFileBytes, "batch file bytes");
        batchFileBytes = builder.batchFileBytes;
        DEFAULT.requirePositive(builder.cancellationRegistrations, "cancellation registrations");
        cancellationRegistrations = builder.cancellationRegistrations;
        publicationCloseTimeout = DurationBounds.requireDurationInNanos(
                builder.publicationCloseTimeout,
                "publication close timeout",
                DurationMinimum.POSITIVE,
                DurationDiagnostic.SUBJECT_DERIVED);
    }

    public static Builder builder() {
        return new Builder();
    }

    @NotApi
    public static ConstructionBounds requireBounds(@Nullable ConstructionBounds bounds) {
        return BuilderLifecycle.require(bounds, BOUNDS_SUBJECT, DEFAULT, Agreement.PLURAL);
    }

    public int items() {
        return items;
    }

    public int slotCandidates() {
        return slotCandidates;
    }

    public int exclusiveLimits() {
        return exclusiveLimits;
    }

    public int exclusiveEvidenceBytes() {
        return exclusiveEvidenceBytes;
    }

    public int erasureEvidenceBytes() {
        return erasureEvidenceBytes;
    }

    public int partitionBytes() {
        return partitionBytes;
    }

    public int identifierLength() {
        return identifierLength;
    }

    public IdentifierAlphabet identifierAlphabet() {
        return identifierAlphabet;
    }

    public int instructionVersionLength() {
        return instructionVersionLength;
    }

    public int displayNameLength() {
        return displayNameLength;
    }

    public int proxyHostLength() {
        return proxyHostLength;
    }

    public int regionLength() {
        return regionLength;
    }

    public int headerFieldBytes() {
        return headerFieldBytes;
    }

    public int usageLexemeLength() {
        return usageLexemeLength;
    }

    public int manifestUtf8Bytes() {
        return manifestUtf8Bytes;
    }

    public int batchSnapshotBytes() {
        return batchSnapshotBytes;
    }

    public int historySnapshotBytes() {
        return historySnapshotBytes;
    }

    public int batchSchemaDepth() {
        return batchSchemaDepth;
    }

    public int batchFileBytes() {
        return batchFileBytes;
    }

    public int cancellationRegistrations() {
        return cancellationRegistrations;
    }

    public Duration publicationCloseTimeout() {
        return publicationCloseTimeout;
    }

    private static BoundRefusal itemCountRefusal(Validation validation) {
        return BoundRefusal.withMessage(validation, RefusalRule.LIMIT_EXCEEDED, ITEM_COUNT_MESSAGE);
    }

    @NotApi
    public static void requireItemCount(int count, String subject, int maximum, BoundRefusal refusal) {
        requireLength(count, subject, maximum, refusal);
    }

    @NotApi
    public static void requireLength(int length, String subject, int maximum, BoundRefusal refusal) {
        if (length > maximum) {
            throw refusal.exceeded(subject);
        }
    }

    @NotApi
    public static void requireUtf16Length(String value, int maximum, String subject, BoundRefusal refusal) {
        requireLength(value.length(), subject, maximum, refusal);
    }

    @NotApi
    public void requireIdentifierText(String text, String subject) {
        BuilderLifecycle.require(text, subject, DEFAULT);
        requireText(text, identifierLength, subject, IDENTIFIER_TEXT);
    }

    public enum IdentifierAlphabet {
        VISIBLE_ASCII,
        UNRESTRICTED
    }

    @NotApi
    public static boolean isPositive(long value) {
        return value > 0;
    }

    @NotApi
    public static boolean isNonnegative(long value) {
        return value >= 0;
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private int items = 1_024;
        private int slotCandidates = 1_024;
        private int exclusiveLimits = 1_024;
        private int exclusiveEvidenceBytes = 16_384;
        private int erasureEvidenceBytes = DEFAULT_ERASURE_EVIDENCE_BYTES;
        private int partitionBytes = 1_024;
        private int identifierLength = 256;
        private IdentifierAlphabet identifierAlphabet = IdentifierAlphabet.VISIBLE_ASCII;
        private int instructionVersionLength = InstructionLimits.VERSION_LENGTH;
        private int displayNameLength = DisplayNameLimits.DEFAULT_LENGTH;
        private int proxyHostLength = ProxyLimits.DEFAULT_HOST_LENGTH;
        private int regionLength = RegionLimits.MAXIMUM_LENGTH;
        private int headerFieldBytes = HeaderLimits.DEFAULT_FIELD_BYTES;
        private int usageLexemeLength = UsageLexemeLimits.DEFAULT_LENGTH;
        private int manifestUtf8Bytes = InstructionLimits.MANIFEST_UTF8_BYTES;
        private int batchSchemaDepth = Integer.MAX_VALUE;
        private int batchSnapshotBytes = DEFAULT_SNAPSHOT_BYTES;
        private int historySnapshotBytes = DEFAULT_SNAPSHOT_BYTES;
        private int batchFileBytes = DEFAULT_BATCH_FILE_BYTES;
        private int cancellationRegistrations = DEFAULT_CANCELLATION_REGISTRATIONS;
        private Duration publicationCloseTimeout = PUBLICATION_CLOSE_TIMEOUT;

        private Builder() {}

        public Builder items(int value) {
            items = value;
            return this;
        }

        public Builder slotCandidates(int value) {
            slotCandidates = value;
            return this;
        }

        public Builder exclusiveLimits(int value) {
            exclusiveLimits = value;
            return this;
        }

        public Builder exclusiveEvidenceBytes(int value) {
            exclusiveEvidenceBytes = value;
            return this;
        }

        public Builder erasureEvidenceBytes(int value) {
            erasureEvidenceBytes = value;
            return this;
        }

        public Builder partitionBytes(int value) {
            partitionBytes = value;
            return this;
        }

        public Builder identifierLength(int value) {
            identifierLength = value;
            return this;
        }

        public Builder identifierAlphabet(IdentifierAlphabet value) {
            identifierAlphabet = BuilderLifecycle.require(value, "identifier alphabet", DEFAULT);
            return this;
        }

        public Builder instructionVersionLength(int value) {
            instructionVersionLength = value;
            return this;
        }

        public Builder displayNameLength(int value) {
            displayNameLength = value;
            return this;
        }

        public Builder proxyHostLength(int value) {
            proxyHostLength = value;
            return this;
        }

        public Builder regionLength(int value) {
            regionLength = value;
            return this;
        }

        public Builder headerFieldBytes(int value) {
            headerFieldBytes = value;
            return this;
        }

        public Builder usageLexemeLength(int value) {
            DEFAULT.requirePositive(value, "usage lexeme length");
            usageLexemeLength = value;
            return this;
        }

        public Builder manifestUtf8Bytes(int value) {
            manifestUtf8Bytes = value;
            return this;
        }

        public Builder batchSnapshotBytes(int value) {
            batchSnapshotBytes = value;
            return this;
        }

        public Builder historySnapshotBytes(int value) {
            historySnapshotBytes = value;
            return this;
        }

        public Builder batchSchemaDepth(int value) {
            DEFAULT.requireNonnegative(value, "batch schema depth");
            batchSchemaDepth = value;
            return this;
        }

        public Builder batchFileBytes(int value) {
            batchFileBytes = value;
            return this;
        }

        public Builder cancellationRegistrations(int value) {
            cancellationRegistrations = value;
            return this;
        }

        public Builder publicationCloseTimeout(Duration value) {
            publicationCloseTimeout = value;
            return this;
        }

        public ConstructionBounds build() {
            lifecycle.consume(DEFAULT, BOUNDS_SUBJECT);
            return new ConstructionBounds(this);
        }
    }
}
