package org.libprunus.document.word;

import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.jspecify.annotations.Nullable;

final class ParsedMarkdown {
    private final MarkdownValues markdownValues;
    private final Node tree;
    private final MarkdownNotes notes;
    private final boolean holdsFootnotes;
    private final MarkdownShape shape;
    private final @Nullable Paragraph inlineParagraph;

    ParsedMarkdown(MarkdownValues markdownValues, Node tree, MarkdownScan scan) {
        this.markdownValues = markdownValues;
        this.tree = tree;
        this.notes = new MarkdownNotes.Available(new MarkdownFootnotes(markdownValues, scan.referenced()));
        this.holdsFootnotes = scan.references() > 0;
        Node first = tree.getFirstChild();
        boolean inline = first == null || first instanceof Paragraph && first.getNext() == null;
        this.shape = inline ? MarkdownShape.INLINE : MarkdownShape.BLOCK;
        this.inlineParagraph = inline && first != null ? (Paragraph) first : null;
    }

    MarkdownShape shape() {
        return shape;
    }

    boolean holdsFootnotes() {
        return holdsFootnotes;
    }

    void renderInline(WordRunInsertion runs, XWPFRun format) {
        MarkdownInlines inlines = new MarkdownInlines(markdownValues.styles(), new MarkdownRuns.Inserting(runs), notes)
                .formattedLike(format);
        if (inlineParagraph == null) {
            inlines.finish();
        } else {
            inlines.render(inlineParagraph);
        }
    }

    void renderBlocks(XWPFParagraph placeholder) {
        try (MarkdownSink.Insertion sink = new MarkdownSink.Insertion(placeholder)) {
            new MarkdownBlocks(markdownValues, sink, notes)
                    .withBaseStyle(placeholder.getStyleID())
                    .render(tree);
            sink.removePlaceholder();
        }
    }

    void appendBlocks() {
        new MarkdownBlocks(markdownValues, new MarkdownSink.AppendingToDocument(markdownValues.document()), notes)
                .render(tree);
    }
}
