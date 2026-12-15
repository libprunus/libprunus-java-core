package org.libprunus.document.word.markdown.content;

import java.util.LinkedHashSet;
import java.util.Map;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.xmlbeans.XmlObject;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.node.Code;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.ListBlock;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.Text;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownShape;
import org.libprunus.document.markdown.MarkdownTree;
import org.libprunus.document.rendering.MarkdownLimits;
import org.libprunus.document.word.packagefile.WordExpansionBudget;
import org.libprunus.document.word.packagefile.WordExpansionBudget.Cost;

public final class ParsedMarkdown {
    private final MarkdownValues markdownValues;
    private final Node tree;
    private final Map<String, FootnoteDefinition> definitions;
    private final MarkdownNotes notes;
    private final boolean holdsFootnotes;
    private final MarkdownShape shape;
    private final @Nullable Paragraph inlineParagraph;

    ParsedMarkdown(MarkdownValues markdownValues, MarkdownTree parsedTree) {
        this.markdownValues = markdownValues;
        this.tree = parsedTree.root();
        definitions = parsedTree.referencedDefinitions();
        this.notes = new MarkdownNotes.Available(new MarkdownFootnotes(markdownValues, definitions));
        this.holdsFootnotes = parsedTree.holdsFootnotes();
        this.shape = parsedTree.shape();
        Node first = tree.getFirstChild();
        this.inlineParagraph = shape == MarkdownShape.INLINE && first != null ? (Paragraph) first : null;
    }

    public void charge(WordExpansionBudget budget, @Nullable XmlObject runProperties) {
        chargeChildren(tree, budget, runProperties);
        if (!definitions.isEmpty()) {
            for (var definition : new LinkedHashSet<>(definitions.values())) {
                budget.charge(new Cost(5, 640), 1);
                chargeChildren(definition, budget, null);
            }
        }
    }

    private static void chargeChildren(Node root, WordExpansionBudget budget, @Nullable XmlObject runProperties) {
        Node node = root.getFirstChild();
        while (node != null) {
            boolean definition = node instanceof FootnoteDefinition;
            if (!definition && !(node instanceof HtmlInline || node instanceof HtmlBlock)) {
                String literal = switch (node) {
                    case Text text -> text.getLiteral();
                    case Code code -> code.getLiteral();
                    case IndentedCodeBlock code -> code.getLiteral();
                    case FencedCodeBlock code -> code.getLiteral();
                    case Link link -> link.getDestination();
                    default -> "";
                };
                long lines = 1;
                for (int index = 0; index < literal.length(); index++) {
                    if (literal.charAt(index) == '\n') lines++;
                }
                long elements = switch (node) {
                    case ListBlock ignored -> 12L * MarkdownLimits.LIST_DEPTH;
                    case Link ignored -> 8;
                    case Image ignored -> 1;
                    case TableCell ignored -> 13;
                    default -> 5 * lines;
                };
                long literalBytes = WordExpansionBudget.escapedBytes(literal);
                if (node instanceof Link link) {
                    literalBytes *= 3;
                    if (link.getTitle() != null) literalBytes += WordExpansionBudget.escapedBytes(link.getTitle());
                }
                budget.charge(new Cost(elements, 128 * elements + literalBytes), 1);
                if (runProperties != null) budget.copy(runProperties, lines);
            }
            if (!definition && node.getFirstChild() != null) {
                node = node.getFirstChild();
            } else {
                while (node != root && node.getNext() == null) node = node.getParent();
                node = node == root ? null : node.getNext();
            }
        }
    }

    public MarkdownShape shape() {
        return shape;
    }

    public boolean holdsFootnotes() {
        return holdsFootnotes;
    }

    public void renderInline(WordRunInsertion runs, XWPFRun format) {
        MarkdownInlines inlines =
                new MarkdownInlines(markdownValues, new MarkdownRuns.Inserting(runs), notes).formattedLike(format);
        if (inlineParagraph == null) {
            inlines.finish();
        } else {
            inlines.render(inlineParagraph);
        }
    }

    public void renderBlocks(XWPFParagraph placeholder) {
        try (MarkdownSink.Insertion sink = new MarkdownSink.Insertion(placeholder)) {
            new MarkdownBlocks(markdownValues, sink, notes)
                    .withBaseStyle(placeholder.getStyleID())
                    .render(tree);
            sink.removePlaceholder();
        }
    }

    public void appendBlocks() {
        new MarkdownBlocks(markdownValues, new MarkdownSink.AppendingToDocument(markdownValues.document()), notes)
                .render(tree);
    }
}
