package org.libprunus.ai.routing;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;

public final class SlotTopology {

    private final SlotRegistration registration;
    private final SlotMode mode;
    private final List<SlotCandidate> candidates;
    private final Map<PhysicalSlot, Duration> hardTaskBounds;

    private SlotTopology(Builder builder) {
        registration = BuilderLifecycle.requireValue(builder.registration, "slot registration", DEFAULT);
        mode = BuilderLifecycle.requireValue(builder.mode, "slot mode", DEFAULT);
        candidates = BuilderLifecycle.requireValue(builder.candidates, "slot candidates", DEFAULT, PLURAL);
        if (!registration.candidates().containsAll(candidates)) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "slot topology candidates",
                    new IllegalArgumentException("Slot topology contains an unregistered candidate"));
        }
        hardTaskBounds = switch (mode) {
            case AFFINITY -> Map.of();
            case EXCLUSIVE -> exclusiveBounds();
        };
    }

    private Map<PhysicalSlot, Duration> exclusiveBounds() {
        Map<PhysicalSlot, Duration> bounds = new HashMap<>();
        for (SlotCandidate candidate : candidates) {
            PhysicalSlot physical = candidate.physical();
            SlotRegistration.ExclusiveLimit limit =
                    registration.exclusiveLimits().get(physical);
            if (limit == null) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "hard task bound",
                        new IllegalArgumentException("Exclusive slots require a registered hard task bound"));
            }
            bounds.put(physical, limit.hardTaskBound());
        }
        return Map.copyOf(bounds);
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public SlotRegistration registration() {
        return registration;
    }

    public SlotMode mode() {
        return mode;
    }

    public List<SlotCandidate> candidates() {
        return candidates;
    }

    @NotApi
    public Map<PhysicalSlot, Duration> hardTaskBounds() {
        return hardTaskBounds;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof SlotTopology value
                && registration.equals(value.registration)
                && mode.equals(value.mode)
                && candidates.equals(value.candidates);
    }

    @Override
    public int hashCode() {
        int hash = registration.hashCode();
        hash = 31 * hash + mode.hashCode();
        return 31 * hash + candidates.hashCode();
    }

    public static final class Builder {

        private static final String NULL_FIELD = "Slot topology" + BuilderLifecycle.NULL_FIELD_MESSAGE_SUFFIX;

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private Optional<SlotRegistration> registration = Optional.empty();
        private Optional<SlotMode> mode = Optional.empty();
        private Optional<List<SlotCandidate>> candidates = Optional.empty();

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder registration(SlotRegistration value) {
            registration = BuilderLifecycle.supplied(value, "registration", NULL_FIELD);
            return this;
        }

        public Builder mode(SlotMode value) {
            mode = BuilderLifecycle.supplied(value, "topology mode", NULL_FIELD);
            return this;
        }

        public Builder candidates(List<SlotCandidate> value) {
            List<?> supplied = BuilderLifecycle.require(value, "slot candidates", DEFAULT, NULL_FIELD);
            ConstructionBounds.requireItemCount(
                    supplied.size(), "slot candidates", bounds.slotCandidates(), SlotRegistration.SLOT_CANDIDATE_COUNT);
            if (supplied.stream().anyMatch(candidate -> !(candidate instanceof SlotCandidate))) {
                throw RuleRefusal.refused(
                        RefusalRule.INVALID_INPUT,
                        "slot candidate",
                        new IllegalArgumentException("Invalid slot candidate"));
            }
            candidates = Optional.of(List.copyOf(value));
            return this;
        }

        public SlotTopology build() {
            lifecycle.consume(DEFAULT, "slot topology");
            return new SlotTopology(this);
        }
    }
}
