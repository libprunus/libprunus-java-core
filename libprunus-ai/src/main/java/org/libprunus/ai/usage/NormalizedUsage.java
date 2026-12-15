package org.libprunus.ai.usage;

import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.Validation.USAGE;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE_FIVE_MINUTES;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE_ONE_HOUR;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;

public final class NormalizedUsage {

    static final Quantity.Unreported UNREPORTED = new Quantity.Unreported();

    private final Map<Dimension, Quantity> original;
    private final Map<Dimension, Quantity.Reported> derived;
    private final WriteTierShape writeTierShape;
    private final List<UsageCheck> checks;

    private NormalizedUsage(Builder builder, WriteTierShape shape) {
        writeTierShape = shape;
        original = builder.original;
        derived = builder.derived;
        checks = builder.checks.freeze();
    }

    private void validateWrites() {
        EnumSet<Dimension> reported = EnumSet.noneOf(Dimension.class);
        original.forEach((dimension, quantity) -> {
            if (quantity instanceof Quantity.Reported) {
                reported.add(dimension);
            }
        });
        EnumSet<Dimension> available = reported.clone();
        for (Dimension dimension : derived.keySet()) {
            if (original.get(dimension) instanceof Quantity.NotApplicable) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "derived count",
                        new IllegalArgumentException("A not-applicable dimension cannot have a derived count"));
            }
            available.add(dimension);
        }
        WriteTiers.validate(writeTierShape, reported, available, checks);
        if (writeTierShape == WriteTierShape.COMPLETE || writeTierShape == WriteTierShape.PARTIAL) {
            Quantity fiveMinutes = original.get(CACHE_WRITE_FIVE_MINUTES);
            Quantity oneHour = original.get(CACHE_WRITE_ONE_HOUR);
            WriteTiers.validateTotal(fiveMinutes, oneHour, original.get(CACHE_WRITE), writeTierShape);
            Quantity.Reported derivedTotal = derived.get(CACHE_WRITE);
            if (derivedTotal != null) {
                WriteTiers.validateTotal(fiveMinutes, oneHour, derivedTotal, writeTierShape);
            }
        }
    }

    @NotApi
    public static Builder builder() {
        return new Builder(new EnumMap<>(Dimension.class));
    }

    static Builder builder(EnumMap<Dimension, Quantity> original) {
        return new Builder(original);
    }

    /** Returns the original quantity for a dimension or an unreported observation. */
    public Quantity quantity(Dimension dimension) {
        return original.getOrDefault(BuilderLifecycle.require(dimension, "dimension", USAGE), UNREPORTED);
    }

    public Optional<Quantity.Reported> derivedQuantity(Dimension dimension) {
        return Optional.ofNullable(derived.get(BuilderLifecycle.require(dimension, "dimension", USAGE)));
    }

    public WriteTierShape writeTierShape() {
        return writeTierShape;
    }

    public List<UsageCheck> checks() {
        return checks;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof NormalizedUsage value
                && original.equals(value.original)
                && derived.equals(value.derived)
                && writeTierShape.equals(value.writeTierShape)
                && checks.equals(value.checks);
    }

    @Override
    public int hashCode() {
        int hash = original.hashCode();
        hash = 31 * hash + derived.hashCode();
        hash = 31 * hash + writeTierShape.hashCode();
        return 31 * hash + checks.hashCode();
    }

    @NotApi
    public static final class Builder {

        private final EnumMap<Dimension, Quantity> original;
        private final EnumMap<Dimension, Quantity.Reported> derived = new EnumMap<>(Dimension.class);
        private final UsageChecks checks = new UsageChecks();
        private @Nullable WriteTierShape writeTierShape;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder(EnumMap<Dimension, Quantity> original) {
            this.original = original;
        }

        public Builder quantity(Dimension dimension, Quantity value) {
            lifecycle.requireOpen(DEFAULT, "normalized usage");
            BuilderLifecycle.require(dimension, "original dimension", USAGE);
            if (BuilderLifecycle.require(value, "original quantity", USAGE) instanceof Quantity.Reported reported
                    && reported.source() == QuantitySource.DERIVED) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "original source",
                        new IllegalArgumentException("Derived source in the original view"));
            }
            if (original.putIfAbsent(dimension, value) != null) {
                throw RuleRefusal.refused(
                        RefusalRule.DUPLICATE,
                        "original dimension",
                        new IllegalArgumentException("Duplicate original dimension"));
            }
            return this;
        }

        Builder derivedQuantity(Dimension dimension, Quantity.Reported value) {
            lifecycle.requireOpen(DEFAULT, "normalized usage");
            BuilderLifecycle.require(dimension, "derived dimension", USAGE);
            if (BuilderLifecycle.require(value, "derived quantity", USAGE).source() != QuantitySource.DERIVED) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "derived source",
                        new IllegalArgumentException("Original source in the derived view"));
            }
            if (derived.putIfAbsent(dimension, value) != null) {
                throw RuleRefusal.refused(
                        RefusalRule.DUPLICATE,
                        "derived dimension",
                        new IllegalArgumentException("Duplicate derived dimension"));
            }
            return this;
        }

        public Builder writeTierShape(WriteTierShape value) {
            lifecycle.requireOpen(DEFAULT, "normalized usage");
            writeTierShape = BuilderLifecycle.require(value, "write tier shape", USAGE);
            return this;
        }

        public Builder check(UsageCheck value) {
            lifecycle.requireOpen(DEFAULT, "normalized usage");
            checks.add(BuilderLifecycle.require(value, "usage check", USAGE));
            return this;
        }

        public NormalizedUsage build() {
            lifecycle.consume(DEFAULT, "normalized usage");
            NormalizedUsage usage =
                    new NormalizedUsage(this, BuilderLifecycle.require(writeTierShape, "write tier shape", DEFAULT));
            usage.validateWrites();
            return usage;
        }

        NormalizedUsage buildNormalized(WriteTierShape shape) {
            lifecycle.consume(DEFAULT, "normalized usage");
            return new NormalizedUsage(this, shape);
        }

        Quantity.@Nullable Reported derivedCount(Dimension dimension) {
            return derived.get(dimension);
        }
    }
}
