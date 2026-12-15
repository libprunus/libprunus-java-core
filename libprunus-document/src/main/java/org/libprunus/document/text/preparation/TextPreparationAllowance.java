package org.libprunus.document.text.preparation;

import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.libprunus.document.markdown.MarkdownBudget;
import org.libprunus.document.markdown.MarkdownSource;
import org.libprunus.document.rendering.MarkdownLimits;
import org.libprunus.document.rendering.RenderingBudgets;

public final class TextPreparationAllowance {
    public static final long DEFAULT_EXPANSION_UNITS = RenderingBudgets.DEFAULT.expansionUnits();

    public enum Counter {
        PLAN_UNITS,
        MARKDOWN_SOURCE_CHARACTERS
    }

    private final long planUnits;
    private final long sourceCharacters;

    private TextPreparationAllowance(Builder builder) {
        planUnits = builder.planUnits;
        sourceCharacters = builder.sourceCharacters;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private long planUnits = Long.MAX_VALUE;
        private long sourceCharacters = Long.MAX_VALUE;

        private Builder() {}

        public Builder planUnits(long remaining) {
            planUnits = nonnegative(remaining);
            return this;
        }

        public Builder markdownSourceCharacters(long remaining) {
            sourceCharacters = nonnegative(remaining);
            return this;
        }

        public TextPreparationAllowance build() {
            return new TextPreparationAllowance(this);
        }
    }

    private static long nonnegative(long value) {
        if (value < 0) throw new IllegalArgumentException("Negative allowance");
        return value;
    }

    public static final class MemberBudget {
        private long planUnits;
        private long sourceCharacters;
        private long tableCells;

        private MemberBudget(MarkdownLimits limits, long units) {
            planUnits = nonnegative(units);
            sourceCharacters = limits.maximumTotalCharacters();
            tableCells = limits.maximumTableCells();
        }

        public static MemberBudget create(MarkdownLimits markdown, long maximumExpansionUnits) {
            return new MemberBudget(markdown, maximumExpansionUnits);
        }

        public long remaining(Counter counter) {
            return switch (counter) {
                case PLAN_UNITS -> planUnits;
                case MARKDOWN_SOURCE_CHARACTERS -> sourceCharacters;
            };
        }

        public void charge(Counter counter, long units) {
            if (nonnegative(units) > remaining(counter))
                throw new IllegalArgumentException("Member allowance exceeded");
            switch (counter) {
                case PLAN_UNITS -> planUnits -= units;
                case MARKDOWN_SOURCE_CHARACTERS -> sourceCharacters -= units;
            }
        }

        public long remainingTableCells() {
            return tableCells;
        }

        public void chargeTableCells(long cells) {
            if (nonnegative(cells) > tableCells) throw new IllegalArgumentException("Member table allowance exceeded");
            tableCells -= cells;
        }
    }

    public static final class Ledger implements MarkdownSource.SectionAllowance, MarkdownBudget.MemberWork {
        private final MemberBudget member;
        private final BooleanSupplier stop;
        private final TextPreparationAllowance batch;
        private final MarkdownBudget parser;
        private long units;
        private long characters;

        public Ledger(
                MemberBudget member, TextPreparationAllowance batch, MarkdownLimits limits, BooleanSupplier stop) {
            this.member = member;
            this.batch = batch;
            this.stop = stop;
            parser = MarkdownBudget.create(limits, stop);
            parser.memberWork(this);
            parser.constrainRetainedSourceCharacters(batch.sourceCharacters);
        }

        public MemberBudget member() {
            return member;
        }

        public BooleanSupplier stop() {
            return stop;
        }

        public MarkdownBudget parser() {
            return parser;
        }

        public long units() {
            return units;
        }

        public long remainingBatchCharacters() {
            return batch.sourceCharacters - retainedCharacters();
        }

        public long retainedCharacters() {
            return characters + parser.retainedSourceCharacters();
        }

        @Override
        public boolean cancelled() {
            return stop.getAsBoolean();
        }

        @Override
        public long remaining(MarkdownBudget.Work counter) {
            return switch (counter) {
                case SOURCE_CHARACTERS -> member.remaining(Counter.MARKDOWN_SOURCE_CHARACTERS);
                case TABLE_CELLS -> member.remainingTableCells();
            };
        }

        @Override
        public void charge(MarkdownBudget.Work counter, long amount) {
            switch (counter) {
                case SOURCE_CHARACTERS -> member.charge(Counter.MARKDOWN_SOURCE_CHARACTERS, amount);
                case TABLE_CELLS -> member.chargeTableCells(amount);
            }
        }

        @Override
        public Optional<MarkdownSource.SectionLimit> reserve(MarkdownSource.SectionCost next) {
            var work = bound(Counter.PLAN_UNITS, next.planUnits(), batch.planUnits - units);
            if (work.isPresent()) return work;
            var source = bound(
                    Counter.MARKDOWN_SOURCE_CHARACTERS,
                    next.markdownSourceCharacters(),
                    batch.sourceCharacters - retainedCharacters());
            if (source.isPresent()) return source;
            member.charge(Counter.PLAN_UNITS, next.planUnits());
            member.charge(Counter.MARKDOWN_SOURCE_CHARACTERS, next.markdownSourceCharacters());
            units += next.planUnits();
            characters += next.markdownSourceCharacters();
            parser.constrainRetainedSourceCharacters(batch.sourceCharacters - retainedCharacters());
            return Optional.empty();
        }

        private Optional<MarkdownSource.SectionLimit> bound(Counter counter, long needed, long remainingBatch) {
            long individual = member.remaining(counter);
            if (nonnegative(needed) <= Math.min(individual, remainingBatch)) return Optional.empty();
            var reason = switch (counter) {
                case PLAN_UNITS -> MarkdownSource.SectionCounter.PLAN_UNITS;
                case MARKDOWN_SOURCE_CHARACTERS -> MarkdownSource.SectionCounter.MARKDOWN_SOURCE_CHARACTERS;
            };
            var bound = MarkdownSource.SectionBound.binding(remainingBatch, individual);
            return Optional.of(new MarkdownSource.SectionLimit(reason, bound));
        }
    }
}
