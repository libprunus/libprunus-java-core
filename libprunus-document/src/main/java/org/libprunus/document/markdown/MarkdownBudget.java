package org.libprunus.document.markdown;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.commonmark.parser.Parser;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.DocumentRefusal.Stage;
import org.libprunus.document.rendering.MarkdownLimits;
import org.libprunus.document.rendering.MarkdownRefusal;

@MarkdownInternal
public final class MarkdownBudget {
    private final MarkdownLimits limits;
    private final BooleanSupplier cancelled;
    private final ListFormat listFormat;
    private @Nullable Parser configuredParser;
    private @Nullable Parser inspectingParser;
    private long sourceCharacters;
    private long tableCells;
    private long retainedSourceCharacters;
    private long retainedSourceAllowance = Long.MAX_VALUE;
    private @Nullable MemberWork memberWork;
    private @Nullable MarkdownRefusal batchBoundReason;

    private MarkdownBudget(MarkdownLimits limits, BooleanSupplier cancelled, ListFormat listFormat) {
        this.limits = Objects.requireNonNull(limits);
        this.cancelled = Objects.requireNonNull(cancelled);
        this.listFormat = listFormat;
    }

    public static MarkdownBudget create(MarkdownLimits limits, BooleanSupplier cancelled) {
        return new MarkdownBudget(limits, cancelled, ListFormat.MARKDOWN);
    }

    @MarkdownInternal(wordOnly = true)
    public static MarkdownBudget forWord(MarkdownLimits limits, BooleanSupplier cancelled) {
        return new MarkdownBudget(limits, cancelled, ListFormat.WORD);
    }

    public void constrainRetainedSourceCharacters(long remaining) {
        retainedSourceAllowance = allowance(remaining, retainedSourceCharacters);
    }

    public void memberWork(MemberWork work) {
        memberWork = Objects.requireNonNull(work);
    }

    public long retainedSourceCharacters() {
        return retainedSourceCharacters;
    }

    public boolean batchBound(MarkdownRefusal reason) {
        return reason == batchBoundReason;
    }

    void beginParse() {
        batchBoundReason = null;
    }

    boolean cancelled() {
        return cancelled.getAsBoolean();
    }

    int maximumNesting() {
        return limits.maximumNesting();
    }

    int maximumListDepth() {
        return switch (listFormat) {
            case MARKDOWN -> Integer.MAX_VALUE;
            case WORD -> MarkdownLimits.LIST_DEPTH;
        };
    }

    MarkdownDepthPreflight checkDepth(CharSequence source) {
        return switch (listFormat) {
            case MARKDOWN -> MarkdownDepthBound.of(source, limits);
            case WORD -> MarkdownDepthBound.forWord(source, limits);
        };
    }

    @Nullable
    MarkdownRefusal chargeSourceCharacters(int units) {
        long total = limits.maximumTotalCharacters() - sourceCharacters;
        long configured = Math.min(limits.maximumSourceCharacters(), total);
        long individual = configured;
        if (memberWork != null) {
            individual = Math.min(individual, memberWork.remaining(Work.SOURCE_CHARACTERS));
        }
        long batch = retainedSourceAllowance - retainedSourceCharacters;
        if (units > Math.min(individual, batch)) {
            if (MarkdownSource.SectionBound.binding(batch, individual) == MarkdownSource.SectionBound.BATCH) {
                batchBoundReason = MarkdownRefusal.SOURCE_LIMIT;
                return MarkdownRefusal.RETAINED_SOURCE_CHARACTERS;
            }
            if (individual < configured) {
                return MarkdownRefusal.MEMBER_SOURCE_CHARACTERS;
            }
            return total < limits.maximumSourceCharacters()
                    ? MarkdownRefusal.TOTAL_CHARACTERS
                    : MarkdownRefusal.SOURCE_LIMIT;
        }
        sourceCharacters += units;
        if (memberWork != null) {
            memberWork.charge(Work.SOURCE_CHARACTERS, units);
        }
        return null;
    }

    int maximumParserTableCells() {
        return MarkdownParsing.tableLimit(limits);
    }

    boolean usesDefaultParserDepth() {
        return limits.maximumOpenBlockParsers() == MarkdownLimits.PARSER_NESTING
                && limits.maximumInlineNesting() == MarkdownLimits.PARSER_NESTING;
    }

    Parser configuredParser() {
        if (configuredParser == null) configuredParser = MarkdownParsing.parser(limits, List.of());
        return configuredParser;
    }

    Parser inspectingParser() {
        if (inspectingParser == null)
            inspectingParser = MarkdownParsing.parser(limits, List.of(root -> MarkdownParsing.inspect(root, this)));
        return inspectingParser;
    }

    long remainingTableCells() {
        long remaining = limits.maximumTableCells() - tableCells;
        if (memberWork != null) {
            remaining = Math.min(remaining, memberWork.remaining(Work.TABLE_CELLS));
        }
        return remaining;
    }

    void chargeTableCells(long units) {
        tableCells += units;
        if (memberWork != null) {
            memberWork.charge(Work.TABLE_CELLS, units);
        }
    }

    MarkdownRefusal tableRefusal(long allowance) {
        return allowance < limits.maximumTableCells() - tableCells
                ? MarkdownRefusal.MEMBER_TABLE_CELLS
                : MarkdownRefusal.TABLE_LIMIT;
    }

    long maximumNodes() {
        return limits.maximumNodes();
    }

    void retain(int sourceLength) {
        retainedSourceCharacters += sourceLength;
    }

    private static long allowance(long remaining, long retained) {
        if (remaining < 0) {
            MarkdownRefusal.RETAINED_ALLOWANCE.log(Stage.CONFIGURE);
            throw new IllegalArgumentException("Remaining allowance must be nonnegative");
        }
        return remaining > Long.MAX_VALUE - retained ? Long.MAX_VALUE : retained + remaining;
    }

    private enum ListFormat {
        MARKDOWN,
        WORD
    }

    public enum Work {
        SOURCE_CHARACTERS,
        TABLE_CELLS
    }

    public interface MemberWork {
        long remaining(Work counter);

        void charge(Work counter, long units);
    }
}
