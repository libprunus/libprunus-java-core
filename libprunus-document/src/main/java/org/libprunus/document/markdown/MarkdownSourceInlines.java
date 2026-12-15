package org.libprunus.document.markdown;

import org.commonmark.ext.footnotes.FootnoteReference;
import org.commonmark.ext.gfm.strikethrough.Strikethrough;
import org.commonmark.ext.task.list.items.TaskListItemMarker;
import org.commonmark.node.Code;
import org.commonmark.node.Emphasis;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.text.Characters;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownEmission.Mode;
import org.libprunus.document.markdown.MarkdownLiteralProjection.Range;
import org.libprunus.document.markdown.MarkdownOccurrence.Placement;
import org.libprunus.document.markdown.MarkdownSource.Insertion;

final class MarkdownSourceInlines {
    private final MarkdownPlanBuilder builder;
    private final @Nullable MarkdownInsertionCursor insertions;
    private final MarkdownInlineFlow flow = new MarkdownInlineFlow();
    private final MarkdownInlineContext context;

    MarkdownSourceInlines(
            MarkdownPlanBuilder builder, @Nullable MarkdownInsertionCursor insertions, MarkdownInlineContext context) {
        this.builder = builder;
        this.insertions = insertions;
        this.context = context;
    }

    void render(Node parent, MarkdownOccurrence occurrence) {
        builder.add(MarkdownVisible.INLINE_START);
        children(parent, occurrence, context);
        flow.finish();
        builder.add(MarkdownVisible.INLINE_END);
    }

    private void children(Node parent, MarkdownOccurrence occurrence, MarkdownInlineContext context) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNext()) {
            render(node, occurrence, context);
        }
    }

    private void render(Node node, MarkdownOccurrence occurrence, MarkdownInlineContext context) {
        switch (node) {
            case Text text -> text(text, occurrence, context);
            case Code code -> {
                visible();
                builder.begin(Mode.RAW);
                String literal = MarkdownSourceCode.replace(
                        builder, occurrence.templateInsertions(insertions), code, code.getLiteral());
                MarkdownSourceCode.inline(builder, literal);
            }
            case Emphasis emphasis -> wrapped(emphasis, occurrence, context, emphasis.getOpeningDelimiter());
            case StrongEmphasis emphasis -> wrapped(emphasis, occurrence, context, emphasis.getOpeningDelimiter());
            case Strikethrough strike -> wrapped(strike, occurrence, context, strike.getOpeningDelimiter());
            case HardLineBreak ignored -> lineBreak(node, "\\\n", occurrence, context);
            case SoftLineBreak ignored -> lineBreak(node, "\n", occurrence, context);
            case Link link -> link(link, occurrence, context);
            case Image image -> {
                String target = image.getDestination();
                String title = image.getTitle();
                requireLine(target, occurrence.at(node), context);
                requireLine(title, occurrence.at(node), context);
                visible();
                builder.begin(Mode.RAW);
                builder.add(MarkdownVisible.HIDE);
                builder.marker("![");
                children(image, occurrence, context.label());
                destination(target, title);
                builder.add(MarkdownVisible.SHOW);
            }
            case HtmlInline html -> {
                String literal = html.getLiteral();
                var range = new Range(0, literal.length());
                requireLine(literal, range, occurrence.at(node), context);
                flow.add(literal, range, context, occurrence.at(node));
                builder.begin(Mode.RAW);
                builder.fragment(literal, range, Mode.HTML);
            }
            case FootnoteReference reference -> {
                visible();
                builder.begin(Mode.RAW);
                var bound = context.inDefinition() ? null : builder.definition(occurrence, reference);
                if (bound == null) {
                    var span = reference.getSourceSpans().getFirst();
                    builder.fragment(
                            occurrence.tree.source(),
                            new Range(span.getInputIndex(), span.getInputIndex() + span.getLength()),
                            Mode.TEXT);
                } else {
                    builder.marker("[^");
                    builder.add(bound.label());
                    builder.marker("]");
                }
            }
            case TaskListItemMarker marker -> {
                builder.begin(Mode.RAW);
                builder.add(marker.isChecked() ? MarkdownVisible.CHECKED : MarkdownVisible.UNCHECKED);
                builder.add(MarkdownVisible.SPACE);
                builder.marker(marker.isChecked() ? "[x] " : "[ ] ");
            }
            default -> throw occurrence.at(node).misplaced();
        }
    }

    private void text(Text node, MarkdownOccurrence occurrence, MarkdownInlineContext context) {
        String value = node.getLiteral();
        int offset = 0;
        var cursor = occurrence.templateInsertions(insertions);
        Insertion insertion;
        while (cursor != null && (insertion = cursor.at(node)) != null) {
            var at = cursor.consume(insertion);
            borrowedText(
                    node, value, new Range(offset, MarkdownInsertions.range(at).start()), occurrence, context);
            builder.split();
            switch (insertion) {
                case Insertion.Text literal -> insertedText(literal, context);
                case Insertion.Markdown markdown -> {
                    var inserted = MarkdownOccurrence.input(markdown.tree(), at);
                    Node paragraph = MarkdownSourceBlocks.inlineParagraph(inserted.tree);
                    if (paragraph == null && MarkdownSourceBlocks.firstBlock(inserted.tree) != null) {
                        endText();
                        throw MarkdownPlanBuilder.misplaced(at.ordinal());
                    }
                    if (paragraph != null) {
                        children(paragraph, inserted, context);
                    }
                }
            }
            builder.coordinate(at);
            builder.split();
            offset = MarkdownInsertions.range(at).endExclusive();
        }
        borrowedText(node, value, new Range(offset, value.length()), occurrence, context);
    }

    private void borrowedText(
            Node node, String value, Range range, MarkdownOccurrence occurrence, MarkdownInlineContext context) {
        if (range.start() != range.endExclusive()) {
            requireLine(value, range, occurrence.at(node), context);
            var transformed = context.hasExposedLabel() || insertions != null && occurrence.isInput()
                    ? occurrence.at(node)
                    : null;
            flow.add(value, range, context, transformed);
            builder.begin(Mode.RAW);
            builder.fragment(value, range, Mode.TEXT);
        }
    }

    private void insertedText(Insertion.Text insertion, MarkdownInlineContext context) {
        String value = insertion.text();
        var range = new Range(0, value.length());
        requireLine(value, range, insertion.at(), context);
        if (!value.isEmpty()) {
            builder.retainedText(value, range);
        }
        flow.insert(value, range, context, insertion.at());
    }

    private static void requireLine(String value, Range range, Placement placement, MarkdownInlineContext context) {
        if (context.isSingleLine()
                && (value.indexOf('\n', range.start(), range.endExclusive()) >= 0
                        || value.indexOf('\r', range.start(), range.endExclusive()) >= 0)) {
            throw placement.misplaced();
        }
    }

    private static void requireLine(@Nullable String value, Placement placement, MarkdownInlineContext context) {
        if (context.isSingleLine() && value != null && Characters.findLineBreak(value, 0) >= 0) {
            throw placement.misplaced();
        }
    }

    private void lineBreak(Node node, String marker, MarkdownOccurrence occurrence, MarkdownInlineContext context) {
        endText();
        if (context.isSingleLine()) {
            throw occurrence.at(node).misplaced();
        }
        builder.begin(Mode.RAW);
        builder.marker(marker);
        builder.add(node instanceof HardLineBreak ? MarkdownVisible.HARD : MarkdownVisible.SOFT);
    }

    private void wrapped(Node node, MarkdownOccurrence occurrence, MarkdownInlineContext context, String delimiter) {
        endText();
        builder.begin(Mode.RAW);
        builder.marker(delimiter);
        children(node, occurrence, context);
        endText();
        builder.begin(Mode.RAW);
        builder.marker(delimiter);
    }

    private void link(Link link, MarkdownOccurrence occurrence, MarkdownInlineContext context) {
        String destination = link.getDestination();
        String title = link.getTitle();
        requireLine(destination, occurrence.at(link), context);
        requireLine(title, occurrence.at(link), context);
        String target = MarkdownLinkTargets.approved(MarkdownLinkTargets.sanitize(destination));
        if (target.isEmpty()) {
            children(link, occurrence, context.exposedLabel());
            return;
        }
        if (context.insideLabel()) {
            throw occurrence.at(link).misplaced();
        }
        endText();
        builder.begin(Mode.RAW);
        builder.marker("[");
        children(link, occurrence, context.label());
        destination(target, title);
    }

    private void destination(String target, @Nullable String title) {
        builder.begin(Mode.RAW);
        builder.marker("](<");
        builder.fragment(target, Mode.DESTINATION);
        builder.marker(">");
        if (title != null) {
            builder.marker(" \"");
            builder.fragment(title, Mode.TITLE);
            builder.marker("\"");
        }
        builder.marker(")");
    }

    private void endText() {
        flow.endText();
    }

    private void visible() {
        flow.visibleNode();
    }
}
