package org.libprunus.document.markdown;

import static org.libprunus.document.rendering.MarkdownLimits.LIST_DEPTH;

import org.libprunus.document.DocumentRefusal.Stage;
import org.libprunus.document.markdown.MarkdownDepthHtml.Html;
import org.libprunus.document.markdown.MarkdownDepthInline.Depth;
import org.libprunus.document.markdown.MarkdownDepthRules.BlockStart;
import org.libprunus.document.markdown.MarkdownDepthRules.Container;
import org.libprunus.document.markdown.MarkdownDepthRules.Leaf;
import org.libprunus.document.rendering.MarkdownLimits;
import org.libprunus.document.rendering.MarkdownRefusal;

final class MarkdownDepthBound {
    private final CharSequence source;
    private final int sourceLength;
    private final MarkdownLimits limits;
    private final MarkdownDepthSyntax syntax;
    private final MarkdownDepthContainers containers;
    private final MarkdownDepthHtml htmlSyntax;
    private final MarkdownDepthReferences references;
    private final MarkdownDepthInline inline;
    private final MarkdownDepthTable table;

    private int nextLineStart;
    private Leaf leaf = Leaf.NONE;
    private char fenceMarker;
    private int fenceLength;
    private Html html = Html.NONE;
    private boolean htmlFinished;
    private int tableColumns;
    private int paragraphLineStart;
    private int paragraphLineEnd;
    private Depth precedingParagraphDepth = Depth.EMPTY;

    private MarkdownDepthBound(CharSequence source, MarkdownLimits limits) {
        this.source = source;
        this.sourceLength = source.length();
        this.limits = limits;
        syntax = new MarkdownDepthSyntax(source);
        containers = new MarkdownDepthContainers(syntax, sourceLength, limits.maximumOpenBlockParsers());
        htmlSyntax = new MarkdownDepthHtml(syntax.lineView());
        references = new MarkdownDepthReferences(syntax);
        inline = new MarkdownDepthInline(syntax, limits.maximumNesting());
        table = new MarkdownDepthTable(syntax, inline);
    }

    static MarkdownDepthPreflight of(CharSequence source, MarkdownLimits limits) {
        return check(source, limits, false);
    }

    static MarkdownDepthPreflight forWord(CharSequence source, MarkdownLimits limits) {
        return check(source, limits, true);
    }

    private static MarkdownDepthPreflight check(CharSequence source, MarkdownLimits limits, boolean wordNumbering) {
        if (source.length() == 0) return new MarkdownDepthPreflight.Within();
        var bound = new MarkdownDepthBound(source, limits);
        while (bound.hasLine()) {
            if (!bound.advanceLine()) return new MarkdownDepthPreflight.Refused(MarkdownRefusal.NESTING_LIMIT);
            if (wordNumbering && bound.listDepth() > LIST_DEPTH) {
                MarkdownRefusal.LIST_DEPTH.log(Stage.DEPTH_PREFLIGHT);
                return new MarkdownDepthPreflight.Refused(MarkdownRefusal.NESTING_LIMIT);
            }
        }
        bound.completeParagraph();
        return bound.inline.exceeded()
                ? new MarkdownDepthPreflight.InspectInline()
                : new MarkdownDepthPreflight.Within();
    }

    private boolean hasLine() {
        return nextLineStart < sourceLength;
    }

    private boolean advanceLine() {
        int start = nextLineStart;
        int end = lineEnd(source, start, sourceLength);
        nextLineStart = afterLine(source, end, sourceLength);
        syntax.beginLine(start, end);
        if (!parseLine()) return refuseLine(MarkdownRefusal.PARSER_NESTING);
        if (containerNesting() > limits.maximumNesting()) return refuseLine(MarkdownRefusal.NESTING_LIMIT);
        if (nonRootFrames() > limits.maximumOpenBlocks()) return refuseLine(MarkdownRefusal.PARSER_NESTING);
        return true;
    }

    private static boolean refuseLine(MarkdownRefusal rule) {
        rule.log(Stage.DEPTH_PREFLIGHT);
        return false;
    }

    private int containerNesting() {
        return containers.containerNesting();
    }

    private int listDepth() {
        return containers.listDepth();
    }

    private long nonRootFrames() {
        return (long) containers.depth() + (leaf == Leaf.NONE ? 0 : 1);
    }

    private static int lineEnd(CharSequence source, int start, int length) {
        int end = start;
        while (end < length) {
            char unit = source.charAt(end);
            if (unit == '\n' || unit == '\r') {
                break;
            }
            end++;
        }
        return end;
    }

    private static int afterLine(CharSequence source, int end, int length) {
        if (end == length) {
            return end;
        }
        int next = end + 1;
        return source.charAt(end) == '\r' && next < length && source.charAt(next) == '\n' ? next + 1 : next;
    }

    private boolean parseLine() {
        int matched = containers.match();
        syntax.findNonSpace();
        boolean matchedParagraph = false;
        boolean lazy = leaf == Leaf.PARAGRAPH || leaf == Leaf.TABLE;

        if (matched == containers.depth()) {
            switch (leaf) {
                case PARAGRAPH -> matchedParagraph = !syntax.blank();
                case FENCE -> {
                    if (syntax.closesFence(fenceMarker, fenceLength)) {
                        leaf = Leaf.NONE;
                    }
                    return true;
                }
                case HTML -> {
                    if (!htmlFinished && (!syntax.blank() || !html.endsOnBlank())) {
                        htmlFinished = htmlSyntax.closesHtml(html);
                        return true;
                    }
                }
                case INDENTED_CODE -> {
                    if (syntax.indented() || syntax.blank()) {
                        return true;
                    }
                }
                case TABLE -> {
                    switch (table.continuation()) {
                        case ROW -> {
                            scanTableRow();
                            return true;
                        }
                        case PIPE_ONLY -> lazy = false;
                        case NONE -> {}
                    }
                }
                case NONE, ATX_HEADING, SETEXT_HEADING, THEMATIC_BREAK -> {}
            }
        }

        BlockStart start = Leaf.PARAGRAPH;
        if (canStartBlock()) {
            if (matchedParagraph && startTable()) {
                return true;
            }
            start = findStart(matchedParagraph, lazy);
        }
        if (start == Leaf.PARAGRAPH && lazy && !syntax.blank()) {
            syntax.moveToNonSpace();
            if (leaf == Leaf.PARAGRAPH) {
                appendParagraph();
            } else {
                scanTableRow();
            }
            return true;
        }

        containers.closeTo(matched);
        completeParagraph();
        leaf = Leaf.NONE;
        return openBlocks(start);
    }

    private boolean canStartBlock() {
        return !syntax.blank() && nonRootFrames() < limits.maximumOpenBlockParsers();
    }

    private boolean startTable() {
        if (paragraphLineStart >= paragraphLineEnd) {
            return false;
        }
        int separatorColumns = table.separatorColumns();
        if (separatorColumns <= 0) {
            return false;
        }
        int headerColumns = table.headerColumns(paragraphLineStart, paragraphLineEnd);
        if (headerColumns < 0 || headerColumns > separatorColumns) {
            return false;
        }

        tableColumns = headerColumns;
        inline.complete(precedingParagraphDepth);
        table.scanRow(paragraphLineStart, paragraphLineEnd, tableColumns);
        leaf = Leaf.TABLE;
        return true;
    }

    private BlockStart findStart(boolean matchedParagraph, boolean lazy) {
        // Extension factories precede the core factories.
        if (syntax.footnote()) {
            return Container.FOOTNOTE;
        }
        if (syntax.quote()) {
            return Container.QUOTE;
        }
        if (syntax.atxHeading()) {
            return Leaf.ATX_HEADING;
        }
        if (matchedParagraph && paragraphLineStart < paragraphLineEnd && syntax.setextHeading()) {
            return Leaf.SETEXT_HEADING;
        }
        if (syntax.fence()) {
            return Leaf.FENCE;
        }
        Html openingHtml = htmlSyntax.html(!matchedParagraph && !lazy);
        if (openingHtml != Html.NONE) {
            html = openingHtml;
            return Leaf.HTML;
        }
        if (syntax.thematicBreak()) {
            return Leaf.THEMATIC_BREAK;
        }
        if (syntax.list(matchedParagraph)) {
            return Container.LIST_ITEM;
        }
        if (syntax.indented() && leaf != Leaf.PARAGRAPH) {
            return Leaf.INDENTED_CODE;
        }
        return Leaf.PARAGRAPH;
    }

    private boolean openBlocks(BlockStart start) {
        while (start instanceof Container container) {
            if (!containers.open(container)) return false;
            syntax.findNonSpace();
            start = canStartBlock() ? findStart(false, false) : Leaf.PARAGRAPH;
        }
        openLeaf((Leaf) start);
        return true;
    }

    private void openLeaf(Leaf start) {
        if (start == Leaf.PARAGRAPH && syntax.blank()) {
            return;
        }

        containers.prepareParent();
        switch (start) {
            case ATX_HEADING -> openAtxHeading();
            case FENCE -> openFence();
            case HTML -> openHtml();
            case PARAGRAPH -> openParagraph();
            case SETEXT_HEADING, THEMATIC_BREAK, INDENTED_CODE -> {}
            case NONE, TABLE -> throw new IllegalStateException("Unexpected leaf at block start: " + start);
        }
        leaf = start;
    }

    private void openAtxHeading() {
        inline.complete(inline.measure(syntax.markerEnd, syntax.atxContentEnd(), 0));
    }

    private void openFence() {
        fenceMarker = syntax.first;
        fenceLength = syntax.markerEnd - syntax.nonSpace;
    }

    private void openHtml() {
        htmlFinished = htmlSyntax.closesHtml(html);
    }

    private void openParagraph() {
        references.reset();
        paragraphLineStart = 0;
        paragraphLineEnd = 0;
        precedingParagraphDepth = Depth.EMPTY;
        syntax.moveToNonSpace();
        appendParagraph();
    }

    private void appendParagraph() {
        if (references.addLine()) {
            paragraphLineStart = 0;
            paragraphLineEnd = 0;
            precedingParagraphDepth = Depth.EMPTY;
            return;
        }

        precedingParagraphDepth = inline.measure(paragraphLineStart, paragraphLineEnd, precedingParagraphDepth);
        paragraphLineStart = syntax.contentStart();
        paragraphLineEnd = syntax.end;
        // The last paragraph line may still become a table header.
        if (references.ordinaryText()) {
            inline.complete(precedingParagraphDepth);
        }
    }

    private void completeParagraph() {
        if (leaf == Leaf.PARAGRAPH) {
            inline.complete(inline.measure(paragraphLineStart, paragraphLineEnd, precedingParagraphDepth));
        }
    }

    private void scanTableRow() {
        table.scanRow(syntax.contentStart(), syntax.end, tableColumns);
    }
}
