package org.libprunus.ai.usage;

import static org.libprunus.ai.construction.ConstructionBounds.isPositive;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.Validation.USAGE;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE;

import java.math.BigInteger;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

/** A group whose observations share the facts needed to price their totals together. */
public final class MeteringGroup {

    private static final BoundRefusal METERED_TOTAL_COUNT =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Too many metered totals");

    private static final int MAX_TOTALS = 2 * Dimension.values().length;

    private final ObservationCount observations;
    private final List<MeteredTotal> totals;
    private final Set<Dimension> notApplicable;
    private final WriteTierShape writeTierShape;
    private final List<UsageCheck> checks;

    private MeteringGroup(Builder builder) {
        observations = BuilderLifecycle.require(builder.observations, "observation count", DEFAULT);
        DEFAULT.requireNonempty(isPositive(observations.value().signum()), "metering group");
        totals = BuilderLifecycle.require(builder.totals, "metered totals", DEFAULT, PLURAL);
        notApplicable = builder.notApplicable;
        writeTierShape = BuilderLifecycle.require(builder.writeTierShape, "write tier shape", DEFAULT);
        checks = builder.checks;
        validateTotals();
    }

    private void validateTotals() {
        EnumMap<Dimension, MeteredTotal> original = new EnumMap<>(Dimension.class);
        EnumMap<Dimension, MeteredTotal> derived = new EnumMap<>(Dimension.class);
        EnumMap<Dimension, QuantityCoverage> coverageByDimension = new EnumMap<>(Dimension.class);
        BigInteger count = observations.value();
        for (MeteredTotal total : totals) {
            Dimension dimension = total.dimension();
            QuantityCoverage coverage = total.coverage();
            boolean reported = count.equals(coverage.reported());
            boolean unreported = count.equals(coverage.missing().unreported());
            if (notApplicable.contains(dimension)
                    || coverage.missing().notApplicable().signum() != 0
                    || !(reported && coverage.missing().unreported().signum() == 0
                            || unreported && coverage.reported().signum() == 0)) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "original group coverage",
                        new IllegalArgumentException("Incompatible original group coverage"));
            }
            QuantityCoverage prior = coverageByDimension.putIfAbsent(dimension, coverage);
            if (prior != null && !prior.equals(coverage)) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "quantity source coverage",
                        new IllegalArgumentException("Inconsistent coverage across quantity sources"));
            }
            if (total.source() == QuantitySource.DERIVED) {
                if (derived.putIfAbsent(dimension, total) != null) {
                    throw RuleRefusal.refused(
                            RefusalRule.DUPLICATE,
                            "derived group total",
                            new IllegalArgumentException("Duplicate derived group total"));
                }
            } else if (!reported || original.putIfAbsent(dimension, total) != null) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "original group source",
                        new IllegalArgumentException("Incompatible original group source"));
            }
        }
        for (MeteredTotal total : derived.values()) {
            if (total.coverage().reported().signum() != 0 && !original.containsKey(total.dimension())) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "original group total",
                        new IllegalArgumentException("Reported original coverage requires an original total"));
            }
        }
        WriteTiers.validate(writeTierShape, original.keySet(), coverageByDimension.keySet(), checks);
        if (writeTierShape == WriteTierShape.COMPLETE || writeTierShape == WriteTierShape.PARTIAL) {
            WriteTiers.validateTotals(original, derived.get(CACHE_WRITE), notApplicable.contains(CACHE_WRITE));
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public ObservationCount observations() {
        return observations;
    }

    public List<MeteredTotal> totals() {
        return totals;
    }

    /** Returns the dimensions that do not apply to any observation in the group. */
    public Set<Dimension> notApplicable() {
        return notApplicable;
    }

    public WriteTierShape writeTierShape() {
        return writeTierShape;
    }

    public List<UsageCheck> checks() {
        return checks;
    }

    public static final class Builder {

        private @Nullable ObservationCount observations;
        private @Nullable List<MeteredTotal> totals;
        private Set<Dimension> notApplicable = Set.of();
        private @Nullable WriteTierShape writeTierShape;
        private List<UsageCheck> checks = List.of();
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        public Builder observations(ObservationCount value) {
            observations = BuilderLifecycle.require(value, "observation count", USAGE);
            return this;
        }

        public Builder totals(List<MeteredTotal> value) {
            ConstructionBounds.requireItemCount(
                    BuilderLifecycle.require(value, "metered totals", USAGE, PLURAL)
                            .size(),
                    "metered totals",
                    MAX_TOTALS,
                    METERED_TOTAL_COUNT);
            totals = List.copyOf(value);
            return this;
        }

        public Builder notApplicable(Set<Dimension> value) {
            notApplicable = Set.copyOf(BuilderLifecycle.require(value, "not applicable dimensions", USAGE, PLURAL));
            return this;
        }

        public Builder writeTierShape(WriteTierShape value) {
            writeTierShape = BuilderLifecycle.require(value, "write tier shape", USAGE);
            return this;
        }

        public Builder checks(List<UsageCheck> value) {
            UsageChecks collected = new UsageChecks();
            BuilderLifecycle.require(value, "usage checks", USAGE, PLURAL).forEach(collected::add);
            checks = collected.freeze();
            return this;
        }

        public MeteringGroup build() {
            lifecycle.consume(DEFAULT, "metering group");
            return new MeteringGroup(this);
        }
    }
}
