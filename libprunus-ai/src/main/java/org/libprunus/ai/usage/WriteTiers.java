package org.libprunus.ai.usage;

import static org.libprunus.ai.usage.Dimension.CACHE_WRITE;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE_FIVE_MINUTES;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE_ONE_HOUR;
import static org.libprunus.ai.usage.UsageIssue.USAGE_PARTITION_CONFLICT;
import static org.libprunus.ai.usage.UsageIssue.WRITE_CONTAINER_INVALID;

import java.math.BigInteger;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

final class WriteTiers {

    static final long OVERFLOW = -1;
    static final Set<Dimension> TIERS;
    static final Set<Dimension> WRITES;

    static {
        EnumSet<Dimension> tiers = EnumSet.noneOf(Dimension.class);
        EnumSet<Dimension> writes = EnumSet.noneOf(Dimension.class);
        for (Dimension dimension : Dimension.values()) {
            if (dimension.isWriteTier()) {
                tiers.add(dimension);
            }
            if (dimension.isWrite()) {
                writes.add(dimension);
            }
        }
        TIERS = Collections.unmodifiableSet(tiers);
        WRITES = Collections.unmodifiableSet(writes);
    }

    private WriteTiers() {}

    static void validate(
            WriteTierShape shape, Set<Dimension> original, Set<Dimension> available, List<UsageCheck> checks) {
        boolean five = original.contains(CACHE_WRITE_FIVE_MINUTES);
        boolean hour = original.contains(CACHE_WRITE_ONE_HOUR);
        boolean compatible = switch (shape) {
            case ABSENT, NOT_APPLICABLE -> Collections.disjoint(available, TIERS);
            case PARTIAL -> !(five && hour);
            case COMPLETE -> five && hour;
            case CONFLICT -> affects(checks, USAGE_PARTITION_CONFLICT);
            case INVALID_CONTAINER -> true;
        };
        if (!compatible || (shape == WriteTierShape.INVALID_CONTAINER) != affects(checks, WRITE_CONTAINER_INVALID)) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSISTENCY,
                    "write tier shape",
                    new IllegalArgumentException("Write tier shape disagrees with usage"));
        }
    }

    static long sumOrOverflow(long fiveMinutes, long oneHour) {
        return fiveMinutes > Long.MAX_VALUE - oneHour ? OVERFLOW : fiveMinutes + oneHour;
    }

    enum TotalRelation {
        UNCONSTRAINED,
        EQUAL,
        AT_MOST,
        REFUSED;

        boolean needsComparison() {
            return this == EQUAL || this == AT_MOST;
        }

        boolean accepts(int knownToTotal) {
            return switch (this) {
                case UNCONSTRAINED -> true;
                case REFUSED -> false;
                case EQUAL -> knownToTotal == 0;
                case AT_MOST -> knownToTotal <= 0;
            };
        }
    }

    static TotalRelation relation(
            boolean totalInapplicable, boolean fiveMinutesReported, boolean oneHourReported, boolean totalReported) {
        boolean tierReported = fiveMinutesReported || oneHourReported;
        if (totalInapplicable) {
            return tierReported ? TotalRelation.REFUSED : TotalRelation.UNCONSTRAINED;
        }
        if (!totalReported || !tierReported) {
            return TotalRelation.UNCONSTRAINED;
        }
        return fiveMinutesReported && oneHourReported ? TotalRelation.EQUAL : TotalRelation.AT_MOST;
    }

    static boolean compatibleTotal(
            @Nullable Quantity fiveMinutes, @Nullable Quantity oneHour, @Nullable Quantity total) {
        Quantity.Reported five = fiveMinutes instanceof Quantity.Reported reported ? reported : null;
        Quantity.Reported hour = oneHour instanceof Quantity.Reported reported ? reported : null;
        Quantity.Reported reportedTotal = total instanceof Quantity.Reported reported ? reported : null;
        TotalRelation relation =
                relation(total instanceof Quantity.NotApplicable, five != null, hour != null, reportedTotal != null);
        if (!relation.needsComparison()) {
            return relation.accepts(0);
        }
        long known = knownOrOverflow(five, hour);
        long totalValue = reportedTotal == null ? 0 : reportedTotal.value();
        return relation.accepts(known == OVERFLOW ? 1 : Long.compare(known, totalValue));
    }

    private static long knownOrOverflow(Quantity.@Nullable Reported five, Quantity.@Nullable Reported hour) {
        if (five == null) {
            return hour == null ? 0 : hour.value();
        }
        return hour == null ? five.value() : sumOrOverflow(five.value(), hour.value());
    }

    private static BigInteger knownSum(@Nullable MeteredTotal five, @Nullable MeteredTotal hour) {
        if (five == null) {
            return hour == null ? BigInteger.ZERO : hour.exactSum();
        }
        return hour == null ? five.exactSum() : five.exactSum().add(hour.exactSum());
    }

    static void validateTotal(
            @Nullable Quantity fiveMinutes,
            @Nullable Quantity oneHour,
            @Nullable Quantity total,
            WriteTierShape shape) {
        requireAgreement(compatibleTotal(fiveMinutes, oneHour, total), shape);
    }

    static void validateTotals(
            Map<Dimension, MeteredTotal> original, @Nullable MeteredTotal derived, boolean totalInapplicable) {
        MeteredTotal five = original.get(CACHE_WRITE_FIVE_MINUTES);
        MeteredTotal hour = original.get(CACHE_WRITE_ONE_HOUR);
        MeteredTotal total = original.get(CACHE_WRITE);
        TotalRelation relation =
                relation(totalInapplicable, five != null, hour != null, total != null || derived != null);
        WriteTierShape shape = five != null && hour != null ? WriteTierShape.COMPLETE : WriteTierShape.PARTIAL;
        if (!relation.needsComparison()) {
            requireAgreement(relation.accepts(0), shape);
            return;
        }
        BigInteger known = knownSum(five, hour);
        requireAgreement(
                (total == null || relation.accepts(known.compareTo(total.exactSum())))
                        && (derived == null || relation.accepts(known.compareTo(derived.exactSum()))),
                shape);
    }

    private static void requireAgreement(boolean agrees, WriteTierShape shape) {
        if (!agrees) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSISTENCY,
                    "cache write",
                    new IllegalArgumentException(
                            shape == WriteTierShape.COMPLETE
                                    ? "Complete write tiers must agree with the total"
                                    : "A reported write tier must fit the applicable total"));
        }
    }

    private static boolean affects(List<UsageCheck> checks, UsageIssue issue) {
        for (UsageCheck check : checks) {
            if (check.issue() == issue) {
                return !Collections.disjoint(check.affected(), WRITES);
            }
        }
        return false;
    }
}
