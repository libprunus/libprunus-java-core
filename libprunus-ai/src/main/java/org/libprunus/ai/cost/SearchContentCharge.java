package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import java.util.Optional;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.usage.Dimension;

/** The independent price of the content a search returns, apart from the price of the searches themselves. */
public sealed interface SearchContentCharge {

    /** Content that is explicitly free. */
    record Free() implements SearchContentCharge {}

    /**
     * Content billed per block, either one block for each billed search or a separately reported block measure.
     *
     * @param blocks the quantity that counts blocks
     * @param perBlock the rate of one block, empty when the tariff does not state it
     */
    record Fixed(QuantitySelection blocks, Optional<UnitRate> perBlock) implements SearchContentCharge {
        public Fixed {
            BuilderLifecycle.require(blocks, "search content blocks", COST);
            BuilderLifecycle.require(perBlock, "search content block rate", COST);
            if (blocks.dimension() != Dimension.SEARCH && blocks.dimension() != Dimension.SEARCH_BLOCKS) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "search content blocks",
                        new IllegalArgumentException("A block charge needs the search or search block quantity"));
            }
        }
    }

    /**
     * Content billed per reported token.
     *
     * @param tokens the quantity that counts content tokens
     * @param perToken the rate of one token, empty when the tariff does not state it
     */
    record Metered(QuantitySelection tokens, Optional<UnitRate> perToken) implements SearchContentCharge {
        public Metered {
            BuilderLifecycle.require(tokens, "search content tokens", COST);
            BuilderLifecycle.require(perToken, "search content token rate", COST);
            if (tokens.dimension() != Dimension.SEARCH_CONTENT_TOKENS) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "search content tokens",
                        new IllegalArgumentException("A token charge needs the search content token quantity"));
            }
        }
    }
}
