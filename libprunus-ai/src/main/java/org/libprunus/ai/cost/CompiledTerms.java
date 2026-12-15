package org.libprunus.ai.cost;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.usage.Dimension;

record CompiledTerms(List<Charge> charges, @Nullable Charge replacementBase) {

    static CompiledTerms compile(PricingTerms terms) {
        List<Charge> charges = new ArrayList<>();
        Charge replacementBase = null;
        boolean hasReplacements = ChargeDimensions.replacesTotalInput(terms.chargeDimensions(), terms.writes());
        for (Rate rate : terms.rates()) {
            if (rate.mode() == RateMode.INDEPENDENT) {
                Dimension dimension = rate.quantity().dimension();
                Charge charge = new Charge(
                        rate.quantity(),
                        coefficient(rate.price()),
                        ChargeDimensions.replacesTotalInput(dimension, terms.writes()));
                if (hasReplacements && dimension == Dimension.TOTAL_INPUT) {
                    replacementBase = charge;
                } else {
                    charges.add(charge);
                }
            }
        }
        for (SearchCharge search : terms.search()) {
            charges.add(new Charge(search.quantity(), coefficient(search.rate()), false));
        }
        terms.contentCharge().ifPresent(content -> {
            switch (content) {
                case SearchContentCharge.Free ignored -> {}
                case SearchContentCharge.Fixed fixed ->
                    charges.add(new Charge(fixed.blocks(), coefficient(fixed.perBlock()), false));
                case SearchContentCharge.Metered metered ->
                    charges.add(new Charge(metered.tokens(), coefficient(metered.perToken()), false));
            }
        });
        return new CompiledTerms(List.copyOf(charges), replacementBase);
    }

    private static @Nullable BigDecimal coefficient(Optional<UnitRate> rate) {
        if (rate.isEmpty()) {
            return null;
        }
        UnitRate declared = rate.orElseThrow();
        return declared.amount().scaleByPowerOfTen(-declared.unit().decimalPlaces());
    }

    record Charge(QuantitySelection quantity, @Nullable BigDecimal coefficient, boolean replacesInput) {}
}
