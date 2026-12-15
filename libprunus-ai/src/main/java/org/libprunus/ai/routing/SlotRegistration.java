package org.libprunus.ai.routing;

import static org.libprunus.ai.construction.ConstructionBounds.BOUNDS_REQUIRED_MESSAGE;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.isPositive;
import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.bytes.Bytes;

public final class SlotRegistration {

    static final BoundRefusal SLOT_CANDIDATE_COUNT =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Too many slot candidates");
    private static final BoundRefusal EXCLUSIVE_LIMIT_COUNT =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Too many exclusive limits");

    private final Set<SlotCandidate> candidates;
    private final Map<PhysicalSlot, ExclusiveLimit> exclusiveLimits;

    private SlotRegistration(Builder builder) {
        candidates = BuilderLifecycle.requireValue(
                builder.candidates, "slot candidates", DEFAULT, "Slot candidates are required");
        exclusiveLimits = BuilderLifecycle.requireValue(
                builder.exclusiveLimits, "exclusive limits", DEFAULT, "Exclusive limits are required");
        Set<PhysicalSlot> registeredSlots =
                candidates.stream().map(SlotCandidate::physical).collect(Collectors.toUnmodifiableSet());
        for (var entry : exclusiveLimits.entrySet()) {
            if (!registeredSlots.contains(entry.getKey())) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "exclusive limits",
                        new IllegalArgumentException("Exclusive limits require registered physical slots"));
            }
            ExclusiveLimit.requireEvidenceSize(entry.getValue().evidence().size(), builder.bounds);
        }
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(BuilderLifecycle.require(bounds, "construction bounds", DEFAULT, BOUNDS_REQUIRED_MESSAGE));
    }

    public Set<SlotCandidate> candidates() {
        return candidates;
    }

    public Map<PhysicalSlot, ExclusiveLimit> exclusiveLimits() {
        return exclusiveLimits;
    }

    public static final class ExclusiveLimit {

        private static final String INVALID_EVIDENCE = "Invalid exclusive slot evidence";
        private static final BoundRefusal EVIDENCE_BYTES =
                BoundRefusal.withMessage(DEFAULT, RefusalRule.INVALID_INPUT, INVALID_EVIDENCE);

        private final Duration hardTaskBound;
        private final int maximumPredictedTokens;
        private final Duration serverTaskLimit;
        private final Bytes evidence;

        public ExclusiveLimit(
                Duration hardTaskBound, int maximumPredictedTokens, Duration serverTaskLimit, Bytes evidence) {
            this.hardTaskBound = DurationBounds.requireDurationInNanos(
                    hardTaskBound, "hard task bound", DurationMinimum.POSITIVE, DurationDiagnostic.SUBJECT_DERIVED);
            this.maximumPredictedTokens = maximumPredictedTokens;
            this.serverTaskLimit = DurationBounds.requireDurationInNanos(
                    serverTaskLimit, "server task limit", DurationMinimum.POSITIVE, DurationDiagnostic.SUBJECT_DERIVED);
            validateCoverage();
            this.evidence = requireEvidence(evidence, PROFILE);
        }

        private ExclusiveLimit(Builder builder) {
            hardTaskBound = DurationBounds.requireDurationInNanos(
                    BuilderLifecycle.require(builder.hardTaskBound, "hard task bound", DEFAULT),
                    "hard task bound",
                    DurationMinimum.POSITIVE,
                    DurationDiagnostic.SUBJECT_DERIVED);
            maximumPredictedTokens = builder.maximumPredictedTokens;
            serverTaskLimit = DurationBounds.requireDurationInNanos(
                    BuilderLifecycle.require(builder.serverTaskLimit, "server task limit", DEFAULT),
                    "server task limit",
                    DurationMinimum.POSITIVE,
                    DurationDiagnostic.SUBJECT_DERIVED);
            validateCoverage();
            evidence = requireEvidence(builder.evidence, builder.bounds);
        }

        public static Builder builder(ConstructionBounds bounds) {
            return new Builder(
                    BuilderLifecycle.require(bounds, "construction bounds", DEFAULT, BOUNDS_REQUIRED_MESSAGE));
        }

        private void validateCoverage() {
            if (!isPositive(maximumPredictedTokens) || hardTaskBound.compareTo(serverTaskLimit) < 0) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "exclusive limits",
                        new IllegalArgumentException("Exclusive limits must cover queueing and execution"));
            }
        }

        private static Bytes requireEvidence(@Nullable Bytes evidence, ConstructionBounds bounds) {
            Bytes supplied = BuilderLifecycle.require(
                    evidence, "exclusive slot evidence", DEFAULT, "Invalid exclusive slot evidence");
            int size = supplied.size();
            DEFAULT.requireCondition(size != 0, "exclusive slot evidence", RefusalRule.INVALID_INPUT, INVALID_EVIDENCE);
            requireEvidenceSize(size, bounds);
            return supplied;
        }

        private static void requireEvidenceSize(int size, ConstructionBounds bounds) {
            requireLength(size, "exclusive slot evidence", bounds.exclusiveEvidenceBytes(), EVIDENCE_BYTES);
        }

        public Duration hardTaskBound() {
            return hardTaskBound;
        }

        public int maximumPredictedTokens() {
            return maximumPredictedTokens;
        }

        public Duration serverTaskLimit() {
            return serverTaskLimit;
        }

        public Bytes evidence() {
            return evidence;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof ExclusiveLimit value
                    && hardTaskBound.equals(value.hardTaskBound)
                    && maximumPredictedTokens == value.maximumPredictedTokens
                    && serverTaskLimit.equals(value.serverTaskLimit)
                    && evidence.equals(value.evidence);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * (31 * hardTaskBound.hashCode() + maximumPredictedTokens) + serverTaskLimit.hashCode())
                    + evidence.hashCode();
        }

        @Override
        public String toString() {
            return "ExclusiveLimit[hardTaskBound=" + hardTaskBound + ", maximumPredictedTokens="
                    + maximumPredictedTokens + ", serverTaskLimit=" + serverTaskLimit + ", evidence=" + evidence
                    + "]";
        }

        public static final class Builder {

            private final ConstructionBounds bounds;
            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private @Nullable Duration hardTaskBound;
            private int maximumPredictedTokens;
            private @Nullable Duration serverTaskLimit;
            private @Nullable Bytes evidence;

            private Builder(ConstructionBounds bounds) {
                this.bounds = bounds;
            }

            public Builder hardTaskBound(Duration value) {
                hardTaskBound = value;
                return this;
            }

            public Builder maximumPredictedTokens(int value) {
                maximumPredictedTokens = value;
                return this;
            }

            public Builder serverTaskLimit(Duration value) {
                serverTaskLimit = value;
                return this;
            }

            public Builder evidence(Bytes value) {
                evidence = value;
                return this;
            }

            public ExclusiveLimit build() {
                lifecycle.consume(DEFAULT, "exclusive limit");
                return new ExclusiveLimit(this);
            }
        }
    }

    public static final class Builder {

        private static final String NULL_FIELD = "Slot registration" + BuilderLifecycle.NULL_FIELD_MESSAGE_SUFFIX;

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private Optional<Set<SlotCandidate>> candidates = Optional.empty();
        private Optional<Map<PhysicalSlot, ExclusiveLimit>> exclusiveLimits = Optional.empty();

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder candidates(Set<SlotCandidate> value) {
            Set<?> supplied = BuilderLifecycle.require(value, "slot candidates", DEFAULT, NULL_FIELD);
            ConstructionBounds.requireItemCount(
                    supplied.size(), "slot candidates", bounds.slotCandidates(), SLOT_CANDIDATE_COUNT);
            if (supplied.stream().anyMatch(candidate -> !(candidate instanceof SlotCandidate))) {
                throw RuleRefusal.refused(
                        RefusalRule.INVALID_INPUT,
                        "slot candidate",
                        new IllegalArgumentException("Invalid slot candidate"));
            }
            candidates = Optional.of(Set.copyOf(value));
            return this;
        }

        public Builder exclusiveLimits(Map<PhysicalSlot, ExclusiveLimit> value) {
            Map<?, ?> supplied = BuilderLifecycle.require(value, "exclusive limits", DEFAULT, NULL_FIELD);
            ConstructionBounds.requireItemCount(
                    supplied.size(), "exclusive limits", bounds.exclusiveLimits(), EXCLUSIVE_LIMIT_COUNT);
            for (Map.Entry<?, ?> entry : supplied.entrySet()) {
                if (!(entry.getKey() instanceof PhysicalSlot) || !(entry.getValue() instanceof ExclusiveLimit)) {
                    throw RuleRefusal.refused(
                            RefusalRule.INVALID_INPUT,
                            "exclusive limit",
                            new IllegalArgumentException("Invalid exclusive slot limit"));
                }
            }
            exclusiveLimits = Optional.of(Map.copyOf(value));
            return this;
        }

        public SlotRegistration build() {
            lifecycle.consume(DEFAULT, "slot registration");
            return new SlotRegistration(this);
        }
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof SlotRegistration value
                && candidates.equals(value.candidates)
                && exclusiveLimits.equals(value.exclusiveLimits);
    }

    @Override
    public int hashCode() {
        return 31 * candidates.hashCode() + exclusiveLimits.hashCode();
    }
}
