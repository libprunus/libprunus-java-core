package org.libprunus.ai.cost;

import static org.libprunus.ai.cost.CostIssue.JOINT_QUANTITY_CONFLICT;
import static org.libprunus.ai.cost.CostIssue.QUANTITY_MISSING;
import static org.libprunus.ai.cost.CostIssue.RATE_MISSING;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.usage.Dimension;

final class PricingEvaluation {

    private final List<CostResult.Component> components = new ArrayList<>();

    List<CostResult.Component> components() {
        return components;
    }

    private final EnumSet<CostIssue> issues = EnumSet.noneOf(CostIssue.class);
    private final MeteredQuantities quantities;
    private @Nullable BigDecimal amount;

    PricingEvaluation(Metering metering, CompiledSchedule schedule) {
        quantities = MeteredQuantities.from(metering);
        apply(schedule.independent());
        ContextRule rule = schedule.context();
        if (rule != null) {
            CompiledTerms band = selectBand(schedule, rule);
            if (band != null) {
                apply(band);
            }
        }
    }

    EnumSet<CostIssue> issues() {
        return issues;
    }

    @Nullable
    BigDecimal amount() {
        return amount;
    }

    private @Nullable CompiledTerms selectBand(CompiledSchedule schedule, ContextRule rule) {
        if (quantities.conflicts(rule.quantity().dimension())) {
            issues.add(JOINT_QUANTITY_CONFLICT);
            return null;
        }
        ContextSelection groupContext = quantities.groupContext();
        if (groupContext != null) {
            return switch (groupContext) {
                case ContextSelection.Selected selected -> registeredBand(schedule.band(selected.band()));
                case ContextSelection.Fallback fallback -> missingContextBand(schedule, rule.missing(), fallback);
                case ContextSelection.NoPricedBand ignored -> {
                    issues.add(quantities.select(rule.quantity()) == null ? QUANTITY_MISSING : RATE_MISSING);
                    yield null;
                }
            };
        }
        BigInteger count = quantities.select(rule.quantity());
        if (count != null) {
            return registeredBand(schedule.band(count));
        }
        return missingContextBand(schedule, rule.missing(), null);
    }

    private @Nullable CompiledTerms missingContextBand(
            CompiledSchedule schedule, MissingContextBand missing, ContextSelection.@Nullable Fallback groupFallback) {
        return switch (missing) {
            case MissingContextBand.Fixed fixed ->
                registeredBand(
                        groupFallback == null || fixed.band().equals(groupFallback.band())
                                ? schedule.band(fixed.band())
                                : null);
            case MissingContextBand.Unpriced ignored -> {
                issues.add(QUANTITY_MISSING);
                yield null;
            }
        };
    }

    private @Nullable CompiledTerms registeredBand(@Nullable CompiledTerms terms) {
        if (terms == null) {
            issues.add(RATE_MISSING);
        }
        return terms;
    }

    private void apply(CompiledTerms terms) {
        CompiledTerms.Charge base = terms.replacementBase();
        BigInteger replacedInput = BigInteger.ZERO;
        CostIssue replacementIssue = null;
        for (CompiledTerms.Charge charge : terms.charges()) {
            Dimension dimension = charge.quantity().dimension();
            Dimension applicable = quantities.applicableChargeDimension(dimension);
            if (applicable == null) {
                continue;
            }
            CostIssue issue = quantities.chargeIssue(dimension, applicable);
            BigInteger measured = issue == null ? quantities.chargeQuantity(charge.quantity(), applicable) : null;
            if (issue == null && measured == null && quantities.invalidCount(applicable)) {
                issue = QUANTITY_MISSING;
            }
            if (base != null && charge.replacesInput()) {
                if (issue == JOINT_QUANTITY_CONFLICT) {
                    replacementIssue = JOINT_QUANTITY_CONFLICT;
                } else if (measured != null) {
                    replacedInput = replacedInput.add(measured);
                } else if (replacementIssue == null) {
                    replacementIssue = QUANTITY_MISSING;
                }
            }
            add(charge, measured, issue);
        }
        if (base != null) {
            applyReplacementBase(base, replacedInput, replacementIssue);
        }
    }

    private void applyReplacementBase(
            CompiledTerms.Charge base, BigInteger replacedInput, @Nullable CostIssue replacementIssue) {
        Dimension dimension = base.quantity().dimension();
        Dimension applicable = quantities.applicableChargeDimension(dimension);
        if (applicable == null) {
            return;
        }
        CostIssue baseIssue = quantities.chargeIssue(dimension, applicable);
        CostIssue issue = baseIssue == null ? replacementIssue : baseIssue;
        BigInteger count = issue == null ? quantities.chargeQuantity(base.quantity(), applicable) : null;
        if (count != null) {
            if (count.compareTo(replacedInput) < 0) {
                add(base, null, JOINT_QUANTITY_CONFLICT);
                return;
            }
            count = count.subtract(replacedInput);
        } else if (issue == null && (replacedInput.signum() != 0 || quantities.invalidCount(applicable))) {
            issue = QUANTITY_MISSING;
        }
        add(base, count, issue);
    }

    private void add(CompiledTerms.Charge charge, @Nullable BigInteger quantity, @Nullable CostIssue issue) {
        BigDecimal coefficient = charge.coefficient();
        var problems = EnumSet.noneOf(CostIssue.class);
        BigDecimal contribution = null;
        if (coefficient == null) {
            problems.add(RATE_MISSING);
        }
        if (issue != null) {
            problems.add(issue);
        } else if (quantity == null && (coefficient == null || coefficient.signum() != 0)) {
            problems.add(QUANTITY_MISSING);
        } else if (coefficient != null) {
            contribution = quantity == null ? coefficient : coefficient.multiply(new BigDecimal(quantity));
            addAmount(contribution);
        }
        issues.addAll(problems);
        components.add(new CostResult.Component(
                charge.quantity().dimension(),
                Optional.ofNullable(quantity),
                Optional.ofNullable(contribution),
                problems));
    }

    private void addAmount(BigDecimal contribution) {
        amount = amount == null ? contribution : amount.add(contribution);
    }
}
