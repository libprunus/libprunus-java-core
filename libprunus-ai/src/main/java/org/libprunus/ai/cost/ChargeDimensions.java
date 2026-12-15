package org.libprunus.ai.cost;

import static org.libprunus.ai.usage.Dimension.CACHE_READ;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE;
import static org.libprunus.ai.usage.Dimension.ORDINARY_INPUT;
import static org.libprunus.ai.usage.Dimension.OUTPUT;
import static org.libprunus.ai.usage.Dimension.REASONING;
import static org.libprunus.ai.usage.Dimension.TOTAL_INPUT;

import java.util.Collections;
import java.util.Set;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.usage.Dimension;

final class ChargeDimensions {

    private ChargeDimensions() {}

    private static boolean hasTier(Set<Dimension> charges) {
        for (Dimension dimension : charges) {
            if (dimension.isWriteTier()) {
                return true;
            }
        }
        return false;
    }

    static boolean replacesTotalInput(Dimension dimension, WriteAccounting writes) {
        return dimension == CACHE_READ || dimension.isWrite() && writes == WriteAccounting.REPLACES_ORDINARY;
    }

    static boolean replacesTotalInput(Set<Dimension> charges, WriteAccounting writes) {
        for (Dimension dimension : charges) {
            if (replacesTotalInput(dimension, writes)) {
                return true;
            }
        }
        return false;
    }

    static boolean hasIncludedReasoning(Overlap reasoning, Set<Dimension> charges) {
        return reasoning == Overlap.INCLUDED && charges.contains(REASONING);
    }

    static void validateCombination(PricingTerms independent, PricingTerms band) {
        Set<Dimension> first = independent.chargeDimensions();
        Set<Dimension> second = band.chargeDimensions();
        if (!Collections.disjoint(first, second)
                || dependsOn(independent, first, band, second)
                || dependsOn(band, second, independent, first)) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "charge dimensions",
                    new IllegalArgumentException("Independent and band charges must be disjoint and self-contained"));
        }
    }

    static boolean overlappingWriteCharges(Set<Dimension> first, Set<Dimension> second) {
        return first.contains(CACHE_WRITE) && hasTier(second);
    }

    static boolean overlappingInputCharges(Set<Dimension> first, Set<Dimension> second) {
        return first.contains(TOTAL_INPUT) && second.contains(ORDINARY_INPUT);
    }

    private static boolean dependsOn(
            PricingTerms firstTerms, Set<Dimension> first, PricingTerms secondTerms, Set<Dimension> second) {
        return overlappingWriteCharges(first, second)
                || overlappingInputCharges(first, second)
                || first.contains(TOTAL_INPUT)
                        && (replacesTotalInput(second, firstTerms.writes())
                                || replacesTotalInput(second, secondTerms.writes()))
                || first.contains(OUTPUT) && hasIncludedReasoning(firstTerms.reasoning(), second);
    }
}
