package org.libprunus.document.word.markdown.content;

import java.math.BigInteger;
import java.util.ArrayDeque;
import org.apache.poi.xwpf.usermodel.Borders;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.task.list.items.TaskListItemMarker;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.ListBlock;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.ThematicBreak;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.structure.content.WordIdentities;

final class MarkdownBlocks {
    private static final String OPEN_BOX = "☐ ";
    private static final String TICKED_BOX = "☒ ";

    private final MarkdownValues markdownValues;
    private final MarkdownSink sink;
    private final MarkdownNotes notes;
    private final MarkdownStyles styles;
    private @Nullable String baseStyleId;
    private int quoteDepth;
    private final ArrayDeque<WordIdentities.Range> pendingRanges = new ArrayDeque<>();
    private @Nullable XWPFParagraph lastParagraph;
    private int listLevel = -1;
    private @Nullable BigInteger pendingNumberId;
    private int pendingLevel;

    MarkdownBlocks(MarkdownValues markdownValues, MarkdownSink sink, MarkdownNotes notes) {
        this.markdownValues = markdownValues;
        this.sink = sink;
        this.notes = notes;
        this.styles = markdownValues.styles();
    }

    MarkdownBlocks withBaseStyle(@Nullable String styleId) {
        baseStyleId = styleId;
        return this;
    }

    void render(Node container) {
        for (Node child = container.getFirstChild(); child != null; child = child.getNext()) {
            block(child);
        }
    }

    private void block(Node node) {
        switch (node) {
            case Paragraph paragraph -> text(paragraph, bodyStyle());
            case Heading heading -> text(heading, styles.heading(heading.getLevel()));
            case BlockQuote quote -> quote(quote);
            case BulletList list -> list(list, markdownValues.numbering().bulletList());
            case OrderedList list ->
                list(
                        list,
                        markdownValues
                                .numbering()
                                .orderedList(new MarkdownNumbering.OrderedStart(listLevel + 1, startOf(list))));
            case FencedCodeBlock code -> code(code.getLiteral());
            case IndentedCodeBlock code -> code(code.getLiteral());
            case HtmlBlock ignored -> {}
            case ThematicBreak ignored -> open(bodyStyle()).setBorderBottom(Borders.SINGLE);
            case TableBlock table -> table(table);
            case FootnoteDefinition ignored -> {}
            case LinkReferenceDefinition ignored -> {}
            default ->
                throw new IllegalStateException(
                        "Unsupported Markdown block: " + node.getClass().getName());
        }
    }

    private void text(Node container, @Nullable String styleId) {
        XWPFParagraph paragraph = open(styleId);
        inlines(paragraph).render(container);
    }

    private XWPFParagraph open(@Nullable String styleId) {
        XWPFParagraph paragraph = sink.newParagraph();
        if (styleId != null) {
            paragraph.setStyle(styleId);
        }
        BigInteger numberId = pendingNumberId;
        if (numberId != null) {
            paragraph.setNumID(numberId);
            paragraph.setNumILvl(BigInteger.valueOf(pendingLevel));
            pendingNumberId = null;
        } else if (indent() > 0) {
            paragraph.setIndentationLeft(indent());
        }
        while (!pendingRanges.isEmpty()) pendingRanges.removeFirst().start(paragraph);
        lastParagraph = paragraph;
        return paragraph;
    }

    private MarkdownInlines inlines(XWPFParagraph paragraph) {
        return new MarkdownInlines(markdownValues, new MarkdownRuns.Appending(paragraph), notes);
    }

    private @Nullable String bodyStyle() {
        String listStyle = listLevel >= 0 ? styles.id(MarkdownStyle.LIST_PARAGRAPH) : null;
        if (listStyle != null) {
            return listStyle;
        }
        String quoteStyle = quoteDepth > 0 ? styles.id(MarkdownStyle.QUOTE) : null;
        return quoteStyle != null ? quoteStyle : baseStyleId;
    }

    private int indent() {
        int listUnits = listLevel < 0 ? 0 : listLevel + 1;
        int quoteUnits = quoteDepth;
        return MarkdownNumbering.indentTwips(listUnits + quoteUnits);
    }

    private static int startOf(OrderedList list) {
        return list.getMarkerStartNumber();
    }

    private void quote(BlockQuote quote) {
        var range = beginRange(WordIdentities.Kind.QUOTE);
        quoteDepth++;
        render(quote);
        endRange(range);
        quoteDepth--;
    }

    private void list(ListBlock list, BigInteger numberId) {
        numberPendingItem();
        listLevel++;
        for (Node item = list.getFirstChild(); item != null; item = item.getNext()) {
            listItem((ListItem) item, numberId);
        }
        listLevel--;
    }

    private void listItem(ListItem item, BigInteger numberId) {
        pendingNumberId = numberId;
        pendingLevel = listLevel;
        String prefix = "";
        for (Node child = item.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof TaskListItemMarker marker) {
                prefix = marker.isChecked() ? TICKED_BOX : OPEN_BOX;
            } else if (child instanceof Paragraph && pendingNumberId != null) {
                inlines(open(bodyStyle())).startingWith(prefix).render(child);
            } else {
                block(child);
            }
        }
        if (pendingNumberId != null) {
            inlines(open(bodyStyle())).startingWith(prefix).finish();
        }
    }

    /** A list or table cannot carry a number, so an item whose first block is one gets an empty numbered paragraph first. */
    private void numberPendingItem() {
        if (pendingNumberId != null) {
            inlines(open(bodyStyle())).finish();
        }
    }

    private WordIdentities.Range beginRange(WordIdentities.Kind kind) {
        var range = markdownValues.identities().allocate(kind);
        pendingRanges.addLast(range);
        lastParagraph = null;
        return range;
    }

    private void endRange(WordIdentities.Range range) {
        XWPFParagraph last = lastParagraph;
        if (last == null) last = open(bodyStyle());
        range.end(last);
    }

    private void code(String literal) {
        var range = beginRange(WordIdentities.Kind.CODE);
        String paragraphStyle = styles.id(MarkdownStyle.CODE_PARAGRAPH);
        String lines = literal.endsWith("\n") ? literal.substring(0, literal.length() - 1) : literal;
        int start = 0;
        int end;
        do {
            end = lines.indexOf('\n', start);
            String line = lines.substring(start, end < 0 ? lines.length() : end);
            XWPFParagraph paragraph = open(paragraphStyle);
            if (!line.isEmpty()) {
                XWPFRun run = paragraph.createRun();
                run.setText(line);
            }
            start = end + 1;
        } while (end >= 0);
        endRange(range);
    }

    private void table(TableBlock block) {
        numberPendingItem();
        if (!pendingRanges.isEmpty()) open(bodyStyle());
        lastParagraph = null;
        XWPFTable table = sink.newTable();
        table.setStyleID(styles.id(MarkdownStyle.TABLE));
        MarkdownTables.fill(table, block, markdownValues, notes);
    }
}
