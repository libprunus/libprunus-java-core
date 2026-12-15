package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;
import static org.libprunus.ai.cost.CostIssue.CURRENCY_MISSING;
import static org.libprunus.ai.cost.CostIssue.PROFILE_UNVERIFIED;
import static org.libprunus.ai.cost.CostIssue.RATE_MISSING;
import static org.libprunus.ai.cost.CostIssue.VERSION_MISSING;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;

public final class Cost {

    private Cost() {}

    public static CostResult calculate(CostInput input) {
        PriceBasis price = BuilderLifecycle.require(input, "cost input", COST).pricing();
        return switch (price) {
            case PriceBasis.Missing _ -> result(null, null, Set.of(VERSION_MISSING));
            case PriceBasis.Pinned pinned -> calculate(input, pinned.version());
        };
    }

    private static CostResult calculate(CostInput input, PriceVersion version) {
        Currency currency = version.currency().orElse(null);
        if (currency == null) {
            return result(null, null, Set.of(CURRENCY_MISSING));
        }
        if (!input.profileVerified()) {
            return result(currency, null, Set.of(PROFILE_UNVERIFIED));
        }
        CompiledSchedule schedule = version.schedule(input.match());
        if (schedule == null) {
            return result(currency, null, Set.of(RATE_MISSING));
        }
        PricingEvaluation evaluation = new PricingEvaluation(input.metering(), schedule);
        return result(currency, evaluation.amount(), evaluation.issues(), evaluation.components());
    }

    private static CostResult result(@Nullable Currency currency, @Nullable BigDecimal amount, Set<CostIssue> issues) {
        return result(currency, amount, issues, List.of());
    }

    private static CostResult result(
            @Nullable Currency currency,
            @Nullable BigDecimal amount,
            Set<CostIssue> issues,
            List<CostResult.Component> components) {
        CostResult.Builder builder = CostResult.builder().issues(issues).components(components);
        if (currency != null) {
            builder.currency(currency);
        }
        if (amount != null) {
            builder.subtotal(amount);
        }
        return builder.build();
    }
}
