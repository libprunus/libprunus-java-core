package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.HashMap;
import java.util.Map;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.ToolNamingRuleId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class ToolNameLimits {

    private final Map<ToolNamingRuleId, Integer> limits;

    private ToolNameLimits(Map<ToolNamingRuleId, Integer> limits) {
        this.limits = Map.copyOf(limits);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public int limit(ToolNamingRuleId rule) {
        Integer maximum = limits.get(require(rule, "tool naming rule", DEFAULT));
        if (maximum == null) {
            throw DEFAULT.invalid(RefusalRule.CONSTRAINT, "tool naming rule", "Tool naming rule is not registered");
        }
        return maximum;
    }

    @NotApi
    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private final Map<ToolNamingRuleId, Integer> limits = new HashMap<>();
        private final ConstructionBounds bounds;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder add(ToolNamingRuleId rule, int maximum) {
            require(rule, "tool naming rule", DEFAULT);
            Integer previous = limits.get(rule);
            if (previous == null) {
                requireItemCount(limits.size() + 1, "tool naming limits", bounds.items(), ITEM_COUNT);
                ToolNames.requireLimit(maximum);
                limits.put(rule, maximum);
            } else if (previous != maximum) {
                throw DEFAULT.invalid(
                        RefusalRule.CONSTRAINT, "tool naming limits", "Tool naming limits conflict for one rule");
            }
            return this;
        }

        public ToolNameLimits build() {
            lifecycle.consume(DEFAULT, "tool naming limits");
            return new ToolNameLimits(limits);
        }
    }
}
