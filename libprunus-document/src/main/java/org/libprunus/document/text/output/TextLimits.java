package org.libprunus.document.text.output;

import java.util.Objects;
import org.libprunus.document.DocumentLimits;
import org.libprunus.document.rendering.MarkdownLimits;
import org.libprunus.document.text.preparation.TextPreparationAllowance;

public final class TextLimits {
    private final org.libprunus.document.rendering.RenderingBudgets budgets;
    private final int maximumOutputBytes;
    private final MarkdownLimits markdownLimits;
    private final long maximumExpansionUnits;

    private TextLimits(Builder builder) {
        if (builder.maximumOutputBytes < 1 || builder.maximumExpansionUnits < 1) {
            throw new IllegalArgumentException("Text limits must be positive");
        }
        budgets = builder.budgets;
        this.maximumExpansionUnits = builder.maximumExpansionUnits;
        this.maximumOutputBytes = builder.maximumOutputBytes;
        this.markdownLimits = builder.markdownLimits;
    }

    public static Builder builder() {
        return new Builder();
    }

    public org.libprunus.document.rendering.RenderingBudgets budgets() {
        return budgets;
    }

    int maximumOutputBytes() {
        return maximumOutputBytes;
    }

    TextPreparationAllowance.MemberBudget newMemberBudget() {
        return TextPreparationAllowance.MemberBudget.create(markdownLimits, maximumExpansionUnits);
    }

    MarkdownLimits markdownLimits() {
        return markdownLimits;
    }

    public static final class Builder {
        private org.libprunus.document.rendering.RenderingBudgets budgets =
                org.libprunus.document.rendering.RenderingBudgets.DEFAULT;
        private int maximumOutputBytes = DocumentLimits.DEFAULT_OUTPUT_BYTES;
        private long maximumExpansionUnits = TextPreparationAllowance.DEFAULT_EXPANSION_UNITS;
        private MarkdownLimits markdownLimits = MarkdownLimits.builder().build();

        private Builder() {}

        public Builder budgets(org.libprunus.document.rendering.RenderingBudgets budgets) {
            this.budgets = Objects.requireNonNull(budgets);
            markdownLimits = budgets.markdown();
            maximumExpansionUnits = budgets.expansionUnits();
            return this;
        }

        public Builder maximumOutputBytes(int maximumOutputBytes) {
            this.maximumOutputBytes = maximumOutputBytes;
            return this;
        }

        public Builder markdownLimits(MarkdownLimits markdownLimits) {
            this.markdownLimits = Objects.requireNonNull(markdownLimits);
            return this;
        }

        public Builder maximumExpansionUnits(long limit) {
            maximumExpansionUnits = limit;
            return this;
        }

        public TextLimits build() {
            return new TextLimits(this);
        }
    }
}
