package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

public final class RetentionBounds {

    private static final String RETENTION_RANGE_MESSAGE =
            "Retention durations must be ordered, nonnegative and fit in nanoseconds";
    private static final DurationDiagnostic RETENTION_RANGE = DurationDiagnostic.fixed(RETENTION_RANGE_MESSAGE);

    private final Duration minimumLife;
    private final Duration maximumRetention;
    private final Set<VerifiedErasure> erasures;

    private RetentionBounds(Builder builder) {
        minimumLife = require(builder.minimumLife, "minimum life", DEFAULT);
        maximumRetention = require(builder.maximumRetention, "maximum retention", DEFAULT);
        Set<VerifiedErasure> erasures = require(builder.erasures, "erasures", DEFAULT, PLURAL);
        requireItemCount(erasures.size(), "verified erasures", builder.bounds.items(), ITEM_COUNT);
        this.erasures = DEFAULT.copyOf(erasures, "verified erasures");
        DurationBounds.requireNonnegative(minimumLife, "retention durations", RETENTION_RANGE);
        if (maximumRetention.compareTo(minimumLife) < 0) {
            throw DEFAULT.invalid(RefusalRule.NONNEGATIVE, "retention durations", RETENTION_RANGE_MESSAGE);
        }
        DurationBounds.requireDurationInNanos(
                maximumRetention, "retention durations", DurationMinimum.NONNEGATIVE, RETENTION_RANGE);
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public Duration minimumLife() {
        return minimumLife;
    }

    public Duration maximumRetention() {
        return maximumRetention;
    }

    @NotApi
    public boolean verifiedErasure() {
        return !erasures.isEmpty();
    }

    public Set<VerifiedErasure> erasures() {
        return erasures;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof RetentionBounds value
                && minimumLife.equals(value.minimumLife)
                && maximumRetention.equals(value.maximumRetention)
                && erasures.equals(value.erasures);
    }

    @Override
    public int hashCode() {
        int hash = minimumLife.hashCode();
        hash = 31 * hash + maximumRetention.hashCode();
        return 31 * hash + erasures.hashCode();
    }

    public static final class Builder {

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable Duration minimumLife;
        private @Nullable Duration maximumRetention;
        private @Nullable Set<VerifiedErasure> erasures;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder minimumLife(Duration value) {
            minimumLife = require(value, "minimum life", DEFAULT);
            return this;
        }

        public Builder maximumRetention(Duration value) {
            maximumRetention = require(value, "maximum retention", DEFAULT);
            return this;
        }

        public Builder erasures(Set<VerifiedErasure> value) {
            erasures = require(value, "erasures", DEFAULT, PLURAL);
            return this;
        }

        public RetentionBounds build() {
            lifecycle.consume(DEFAULT, "retention bounds");
            return new RetentionBounds(this);
        }
    }
}
