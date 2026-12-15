package org.libprunus.ai.cost;

import static org.libprunus.ai.cost.CostIssue.JOINT_QUANTITY_CONFLICT;
import static org.libprunus.ai.cost.CostIssue.QUANTITY_MISSING;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE;
import static org.libprunus.ai.usage.QuantitySource.DERIVED;
import static org.libprunus.ai.usage.UsageIssue.USAGE_PARTITION_CONFLICT;
import static org.libprunus.ai.usage.UsageIssue.WRITE_CONTAINER_INVALID;

import java.math.BigInteger;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.usage.Dimension;
import org.libprunus.ai.usage.MeteredTotal;
import org.libprunus.ai.usage.NormalizedUsage;
import org.libprunus.ai.usage.Quantity;
import org.libprunus.ai.usage.QuantitySource;
import org.libprunus.ai.usage.UsageCheck;
import org.libprunus.ai.usage.UsageIssue;
import org.libprunus.ai.usage.WriteTierShape;

abstract sealed class MeteredQuantities {

    private final WriteTierShape writeShape;
    private final Set<Dimension> conflicts;
    private final Set<Dimension> invalidOriginal;
    private final Set<Dimension> invalidDerived;

    private MeteredQuantities(WriteTierShape writeShape, List<UsageCheck> checks) {
        this.writeShape = writeShape;
        conflicts = affected(checks, USAGE_PARTITION_CONFLICT);
        invalidOriginal = affected(checks, UsageIssue.COUNT_INVALID);
        invalidDerived = affected(checks, UsageIssue.DERIVED_COUNT_OUT_OF_RANGE);
    }

    private static Set<Dimension> affected(List<UsageCheck> checks, UsageIssue issue) {
        for (UsageCheck check : checks) {
            if (check.issue() == issue) {
                return check.affected();
            }
        }
        return Set.of();
    }

    static MeteredQuantities from(Metering metering) {
        return switch (metering) {
            case Metering.Call call -> new Call(call.usage());
            case Metering.Group group -> new Group(group);
        };
    }

    @Nullable
    Dimension applicableChargeDimension(Dimension dimension) {
        Dimension charge = writeShape.chargeDimension(dimension);
        return charge == null || notApplicable(charge) ? null : charge;
    }

    @Nullable
    CostIssue chargeIssue(Dimension dimension, Dimension applicable) {
        if (conflicts(dimension) || dimension != applicable && conflicts(applicable)) {
            return JOINT_QUANTITY_CONFLICT;
        }
        if (dimension.isWriteTier() && writeShape.tierIssue() == WRITE_CONTAINER_INVALID) {
            return QUANTITY_MISSING;
        }
        return applicable == CACHE_WRITE && writeShape.withholdsTotalWrite() ? QUANTITY_MISSING : null;
    }

    @Nullable
    BigInteger chargeQuantity(QuantitySelection selection, Dimension applicable) {
        return select(applicable, selection.sources(), applicable != selection.dimension());
    }

    boolean conflicts(Dimension dimension) {
        return conflicts.contains(dimension)
                || dimension.isWrite() && writeShape.tierIssue() == USAGE_PARTITION_CONFLICT;
    }

    boolean invalidCount(Dimension dimension) {
        return invalidOriginal.contains(dimension) || invalidDerived.contains(dimension);
    }

    @Nullable
    BigInteger select(QuantitySelection selection) {
        if (selection.dimension().isWriteTier() && writeShape.tierIssue() == WRITE_CONTAINER_INVALID) {
            return null;
        }
        return select(selection.dimension(), selection.sources(), false);
    }

    abstract @Nullable ContextSelection groupContext();

    abstract boolean notApplicable(Dimension dimension);

    abstract @Nullable BigInteger select(Dimension dimension, Set<QuantitySource> sources, boolean originalOnly);

    private static final class Call extends MeteredQuantities {

        private final NormalizedUsage usage;

        private Call(NormalizedUsage usage) {
            super(usage.writeTierShape(), usage.checks());
            this.usage = usage;
        }

        @Override
        @Nullable
        ContextSelection groupContext() {
            return null;
        }

        @Override
        boolean notApplicable(Dimension dimension) {
            return usage.quantity(dimension) instanceof Quantity.NotApplicable;
        }

        @Override
        @Nullable
        BigInteger select(Dimension dimension, Set<QuantitySource> sources, boolean originalOnly) {
            if (usage.quantity(dimension) instanceof Quantity.Reported reported
                    && sources.contains(reported.source())) {
                return BigInteger.valueOf(reported.value());
            }
            if (!originalOnly && sources.contains(DERIVED)) {
                Quantity.Reported derived = usage.derivedQuantity(dimension).orElse(null);
                if (derived != null) {
                    return BigInteger.valueOf(derived.value());
                }
            }
            return null;
        }
    }

    private static final class Group extends MeteredQuantities {

        private final Metering.Group metering;

        private Group(Metering.Group metering) {
            super(metering.usage().writeTierShape(), metering.usage().checks());
            this.metering = metering;
        }

        @Override
        ContextSelection groupContext() {
            return metering.context();
        }

        @Override
        boolean notApplicable(Dimension dimension) {
            return metering.usage().notApplicable().contains(dimension);
        }

        @Override
        @Nullable
        BigInteger select(Dimension dimension, Set<QuantitySource> sources, boolean originalOnly) {
            BigInteger derived = null;
            for (MeteredTotal total : metering.usage().totals()) {
                if (total.dimension() == dimension && sources.contains(total.source())) {
                    if (total.source() != DERIVED) {
                        return total.exactSum();
                    }
                    if (!originalOnly) {
                        derived = total.exactSum();
                    }
                }
            }
            return derived;
        }
    }
}
