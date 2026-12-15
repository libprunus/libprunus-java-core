package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.COST;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.usage.Dimension;

public final class PricingTerms {

    private static final BoundRefusal SEARCH_CHARGE_COUNT =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.DUPLICATE, "Duplicate search charge");

    private static final BoundRefusal ORDINARY_RATE_COUNT =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Too many ordinary rate declarations");

    private static final int MAX_RATES = (int) java.util.Arrays.stream(Dimension.values())
            .filter(Dimension::isRateDimension)
            .count();

    private final List<Rate> rates;
    private final WriteAccounting writes;
    private final Overlap reasoning;
    private final Overlap searchContent;
    private final List<SearchCharge> search;
    private final Optional<SearchContentCharge> contentCharge;
    private final Set<Dimension> chargeDimensions;

    private PricingTerms(Builder builder) {
        rates = builder.rates;
        writes = BuilderLifecycle.require(builder.writes, "write accounting", DEFAULT);
        reasoning = BuilderLifecycle.require(builder.reasoning, "reasoning overlap", DEFAULT);
        searchContent = BuilderLifecycle.require(builder.searchContent, "search content overlap", DEFAULT);
        search = builder.search;
        contentCharge = builder.contentCharge;
        chargeDimensions = validateCharges();
    }

    public static Builder builder() {
        return new Builder();
    }

    public List<Rate> rates() {
        return rates;
    }

    public WriteAccounting writes() {
        return writes;
    }

    public Overlap reasoning() {
        return reasoning;
    }

    public Overlap searchContent() {
        return searchContent;
    }

    public List<SearchCharge> search() {
        return search;
    }

    public Optional<SearchContentCharge> contentCharge() {
        return contentCharge;
    }

    Set<Dimension> chargeDimensions() {
        return chargeDimensions;
    }

    private Set<Dimension> validateCharges() {
        EnumSet<Dimension> declared = EnumSet.noneOf(Dimension.class);
        EnumSet<Dimension> independent = EnumSet.noneOf(Dimension.class);
        for (Rate rate : rates) {
            Dimension dimension = rate.quantity().dimension();
            if (!declared.add(dimension)) {
                throw RuleRefusal.refused(
                        RefusalRule.DUPLICATE,
                        "rate dimension",
                        new IllegalArgumentException("Duplicate rate dimension"));
            }
            if (rate.mode() == RateMode.INDEPENDENT) {
                independent.add(dimension);
            }
        }
        if (ChargeDimensions.hasIncludedReasoning(reasoning, independent)) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "reasoning charge",
                    new IllegalArgumentException("Included reasoning cannot have an independent charge"));
        }
        if (!search.isEmpty()) {
            independent.add(Dimension.SEARCH);
        }
        if (contentCharge.isPresent()) {
            switch (contentCharge.orElseThrow()) {
                case SearchContentCharge.Free ignored -> {}
                case SearchContentCharge.Fixed fixed ->
                    independent.add(fixed.blocks().dimension());
                case SearchContentCharge.Metered metered ->
                    independent.add(metered.tokens().dimension());
            }
        }
        if (ChargeDimensions.overlappingWriteCharges(independent, independent)) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "write charges",
                    new IllegalArgumentException("Total writes and write tiers cannot both be charged"));
        }
        if (ChargeDimensions.overlappingInputCharges(independent, independent)) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "input charges",
                    new IllegalArgumentException("Total and ordinary input cannot both be charged"));
        }
        return Set.copyOf(independent);
    }

    public static final class Builder {

        private List<Rate> rates = List.of();
        private @Nullable WriteAccounting writes;
        private @Nullable Overlap reasoning;
        private @Nullable Overlap searchContent;
        private List<SearchCharge> search = List.of();
        private Optional<SearchContentCharge> contentCharge = Optional.empty();
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        public Builder rates(List<Rate> value) {
            ConstructionBounds.requireItemCount(
                    BuilderLifecycle.require(value, "rates", COST, PLURAL).size(),
                    "ordinary rates",
                    MAX_RATES,
                    ORDINARY_RATE_COUNT);
            rates = List.copyOf(value);
            return this;
        }

        public Builder writes(WriteAccounting value) {
            writes = BuilderLifecycle.require(value, "write accounting", COST);
            return this;
        }

        public Builder reasoning(Overlap value) {
            reasoning = BuilderLifecycle.require(value, "reasoning overlap", COST);
            return this;
        }

        public Builder searchContent(Overlap value) {
            searchContent = BuilderLifecycle.require(value, "search content overlap", COST);
            return this;
        }

        public Builder search(List<SearchCharge> value) {
            ConstructionBounds.requireItemCount(
                    BuilderLifecycle.require(value, "search", COST).size(), "search charge", 1, SEARCH_CHARGE_COUNT);
            search = List.copyOf(value);
            return this;
        }

        public Builder contentCharge(SearchContentCharge value) {
            contentCharge = Optional.of(BuilderLifecycle.require(value, "search content charge", COST));
            return this;
        }

        public PricingTerms build() {
            lifecycle.consume(DEFAULT, "pricing terms");
            return new PricingTerms(this);
        }
    }
}
