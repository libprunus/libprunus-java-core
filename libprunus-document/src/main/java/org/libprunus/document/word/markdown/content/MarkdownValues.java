package org.libprunus.document.word.markdown.content;

import java.util.Optional;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.libprunus.document.markdown.MarkdownBudget;
import org.libprunus.document.markdown.MarkdownParse;
import org.libprunus.document.markdown.MarkdownParsing;
import org.libprunus.document.rendering.MarkdownRefusal;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.structure.content.WordIdentities;
import org.libprunus.document.word.value.WordValueRefusal;

public final class MarkdownValues {
    private final XWPFDocument document;
    private final WordLimits limits;
    private final MarkdownBudget budget;
    private final MarkdownStyles styles;
    final MarkdownDestinations destinations;
    private final WordIdentities identities;
    private final MarkdownNumbering numbering;
    private final MarkdownFootnoteStore footnotes;

    public MarkdownValues(XWPFDocument document, WordLimits limits, WordIdentities identities, MarkdownBudget budget) {
        this(document, limits, identities, MarkdownDestinations.CHECKED_PACKAGE, budget);
    }

    MarkdownValues(
            XWPFDocument document,
            WordLimits limits,
            WordIdentities identities,
            MarkdownDestinations destinations,
            MarkdownBudget budget) {
        this.destinations = destinations;
        this.identities = identities;
        this.document = document;
        this.limits = limits;
        this.budget = budget;
        this.styles = new MarkdownStyles(document);
        this.numbering = new MarkdownNumbering(document);
        this.footnotes = new MarkdownFootnoteStore(document);
    }

    public long retainedSourceCharacters() {
        return budget.retainedSourceCharacters();
    }

    XWPFDocument document() {
        return document;
    }

    MarkdownStyles styles() {
        return styles;
    }

    WordIdentities identities() {
        return identities;
    }

    MarkdownNumbering numbering() {
        return numbering;
    }

    MarkdownFootnoteStore footnotes() {
        return footnotes;
    }

    static MarkdownValue refusalFor(MarkdownRefusal reason) {
        return reason == MarkdownRefusal.CANCELLED
                ? new MarkdownValue.Cancelled()
                : new MarkdownValue.Refused(wordRefusal(reason));
    }

    public static WordValueRefusal wordRefusal(MarkdownRefusal reason) {
        return switch (reason) {
            case SOURCE_LIMIT, TABLE_LIMIT -> WordValueRefusal.VALUE_TOO_LONG;
            case NESTING_LIMIT -> WordValueRefusal.NESTING_TOO_DEEP;
            case NODE_LIMIT -> WordValueRefusal.NODE_LIMIT;
            case CANCELLED,
                    TOTAL_CHARACTERS,
                    RETAINED_SOURCE_CHARACTERS,
                    MEMBER_SOURCE_CHARACTERS,
                    MEMBER_TABLE_CELLS,
                    PARSER_TABLE_CELLS,
                    PARSER_NESTING,
                    LIST_DEPTH,
                    RETAINED_ALLOWANCE,
                    SCALAR_MARKDOWN -> throw new IllegalArgumentException("Expected a Markdown value refusal");
        };
    }

    public MarkdownValue parse(String value) {
        return nativeValue(analyze(value));
    }

    public record ReportParse(MarkdownValue value, Optional<MarkdownRefusal> refusal) {}

    public ReportParse parseReport(String value) {
        var parsed = analyze(value);
        return new ReportParse(
                nativeValue(parsed),
                parsed instanceof MarkdownParse.Refused refused ? Optional.of(refused.reason()) : Optional.empty());
    }

    private MarkdownParse analyze(String value) {
        if (!limits.allowsValue(value)) return new MarkdownParse.Refused(MarkdownRefusal.SOURCE_LIMIT);
        return MarkdownParsing.parse(value, budget);
    }

    private MarkdownValue nativeValue(MarkdownParse parsed) {
        return switch (parsed) {
            case MarkdownParse.Refused refused ->
                budget.batchBound(refused.reason()) ? new MarkdownValue.SourceLimited() : refusalFor(refused.reason());
            case MarkdownParse.Parsed accepted -> new MarkdownValue.Parsed(new ParsedMarkdown(this, accepted.tree()));
        };
    }
}
