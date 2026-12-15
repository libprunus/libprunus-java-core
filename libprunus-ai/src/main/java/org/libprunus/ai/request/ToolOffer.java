package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;

public sealed interface ToolOffer permits ToolOffer.AnswerOnly, ToolOffer.Offered {
    record AnswerOnly() implements ToolOffer {}

    final class Offered implements ToolOffer {

        private final List<FunctionTool> tools;
        private final ToolSelectionMode selection;

        public Offered(List<FunctionTool> tools, ToolSelectionMode selection) {
            this(tools, selection, PROFILE);
        }

        public Offered(List<FunctionTool> tools, ToolSelectionMode selection, ConstructionBounds bounds) {
            requireBounds(bounds);
            require(tools, "offered tools", DEFAULT, PLURAL);
            requireItemCount(tools.size(), "offered tools", bounds.items(), ITEM_COUNT);
            require(selection, "tool selection mode", DEFAULT);
            tools = DEFAULT.copyOf(tools, "offered tools");
            this.tools = tools;
            this.selection = selection;
        }

        public List<FunctionTool> tools() {
            return tools;
        }

        public ToolSelectionMode selection() {
            return selection;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Offered value && tools.equals(value.tools) && selection == value.selection;
        }

        @Override
        public int hashCode() {
            return 31 * tools.hashCode() + selection.hashCode();
        }

        @Override
        public String toString() {
            return "Offered[tools=" + tools + ", selection=" + selection + "]";
        }
    }
}
