package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.COST;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.MeteringRuleId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public final class PriceVersion {

    private final PriceIdentity identity;
    private final Optional<Currency> currency;
    private final List<PriceSchedule> schedules;
    private final Map<PriceMatch, CompiledSchedule> compiled;

    private PriceVersion(Builder builder) {
        identity = BuilderLifecycle.require(builder.identity, "identity", DEFAULT);
        currency = builder.currency;
        schedules = BuilderLifecycle.require(builder.schedules, "schedules", DEFAULT, PLURAL);
        compiled = compile(schedules);
    }

    public static Builder builder() {
        return new Builder();
    }

    public PriceIdentity identity() {
        return identity;
    }

    public Optional<Currency> currency() {
        return currency;
    }

    public List<PriceSchedule> schedules() {
        return schedules;
    }

    @Nullable
    CompiledSchedule schedule(PriceMatch match) {
        return compiled.get(match);
    }

    private static Map<PriceMatch, CompiledSchedule> compile(List<PriceSchedule> schedules) {
        Map<PriceMatch, CompiledSchedule> indexed = new HashMap<>();
        Map<MeteringRuleId, SearchBinding> searchBindings = new HashMap<>();
        for (PriceSchedule schedule : schedules) {
            PriceMatch match = schedule.match();
            if (indexed.containsKey(match)) {
                throw RuleRefusal.refused(
                        RefusalRule.DUPLICATE,
                        "price match",
                        new IllegalArgumentException("Duplicate full price match"));
            }
            bindSearch(searchBindings, match.rule(), schedule.independent());
            for (PricingTerms band : schedule.bands().values()) {
                bindSearch(searchBindings, match.rule(), band);
            }
            indexed.put(match, new CompiledSchedule(schedule));
        }
        return Map.copyOf(indexed);
    }

    private static void bindSearch(
            Map<MeteringRuleId, SearchBinding> bindings, MeteringRuleId rule, PricingTerms terms) {
        for (SearchCharge charge : terms.search()) {
            SearchBinding binding = new SearchBinding(charge.billingUnit(), charge.conversion());
            SearchBinding prior = bindings.putIfAbsent(rule, binding);
            if (prior != null && !prior.equals(binding)) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "search metering rule",
                        new IllegalArgumentException("A metering rule requires one search unit and conversion"));
            }
        }
    }

    private record SearchBinding(SearchBillingUnit unit, SearchConversionVersion conversion) {}

    public static final class Builder {

        private @Nullable PriceIdentity identity;
        private Optional<Currency> currency = Optional.empty();
        private @Nullable List<PriceSchedule> schedules;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        public Builder identity(PriceIdentity value) {
            identity = BuilderLifecycle.require(value, "identity", COST);
            return this;
        }

        public Builder currency(Currency value) {
            Currency supplied = BuilderLifecycle.require(value, "currency", COST);
            String code = supplied.getCurrencyCode();
            if (supplied.getDefaultFractionDigits() < 0 || !hasCurrencyAlphabet(code)) {
                throw COST.invalid(RefusalRule.CURRENCY, "currency", "Price currency must be a measurable currency");
            }
            currency = Optional.of(supplied);
            return this;
        }

        private static boolean hasCurrencyAlphabet(String code) {
            for (int index = 0; index < code.length(); index++) {
                char letter = code.charAt(index);
                if (letter < 'A' || letter > 'Z') {
                    return false;
                }
            }
            return code.length() == 3;
        }

        public Builder schedules(List<PriceSchedule> value) {
            schedules = List.copyOf(BuilderLifecycle.require(value, "schedules", COST, PLURAL));
            return this;
        }

        public PriceVersion build() {
            lifecycle.consume(DEFAULT, "price version");
            return new PriceVersion(this);
        }
    }
}
