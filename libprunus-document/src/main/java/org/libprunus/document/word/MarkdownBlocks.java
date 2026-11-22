package org.libprunus.document.word;

import java.math.BigInteger;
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

final class MarkdownBlocks {
    private static final String OPEN_BOX = "☐ ";
    private static final String TICKED_BOX = "☒ ";

    private final MarkdownValues markdownValues;
    private final MarkdownSink sink;
    private final MarkdownNotes notes;
    private final MarkdownStyles styles;
    private @Nullable String baseStyleId;
    private int quoteDepth;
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
                                .orderedList(
                                        new MarkdownNumbering.OrderedStart(clamped(listLevel + 1), startOf(list))));
            case FencedCodeBlock code -> code(code.getLiteral());
            case IndentedCodeBlock code -> code(code.getLiteral());
            case HtmlBlock html -> html(html.getLiteral());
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
        return paragraph;
    }

    private MarkdownInlines inlines(XWPFParagraph paragraph) {
        return new MarkdownInlines(styles, new MarkdownRuns.Appending(paragraph), notes);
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
        int listUnits = listLevel < 0 ? 0 : clamped(listLevel) + 1;
        int quoteUnits = quoteDepth > 0 && styles.id(MarkdownStyle.QUOTE) == null ? quoteDepth : 0;
        return MarkdownNumbering.indentTwips(listUnits + quoteUnits);
    }

    private static int clamped(int level) {
        return Math.min(level, MarkdownNumbering.LEVELS - 1);
    }

    private static int startOf(OrderedList list) {
        return list.getMarkerStartNumber();
    }

    private void quote(BlockQuote quote) {
        quoteDepth++;
        render(quote);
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
        pendingLevel = clamped(listLevel);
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

    private void code(String literal) {
        String paragraphStyle = styles.id(MarkdownStyle.CODE_PARAGRAPH);
        String lines = literal.endsWith("\n") ? literal.substring(0, literal.length() - 1) : literal;
        int start = 0;
        int end;
        do {
            end = lines.indexOf('\n', start);
            String line = lines.substring(start, end < 0 ? lines.length() : end);
            XWPFParagraph paragraph = open(paragraphStyle != null ? paragraphStyle : bodyStyle());
            if (!line.isEmpty()) {
                XWPFRun run = paragraph.createRun();
                if (paragraphStyle == null) {
                    run.setFontFamily(MarkdownStyles.MONOSPACE_FONT);
                }
                run.setText(line);
            }
            start = end + 1;
        } while (end >= 0);
    }

    private void html(String literal) {
        plainParagraph(literal.stripTrailing());
    }

    private void plainParagraph(String text) {
        MarkdownInlines inlines = inlines(open(bodyStyle()));
        inlines.literal(text);
        inlines.finish();
    }

    private void table(TableBlock block) {
        numberPendingItem();
        XWPFTable table = sink.newTable();
        String tableStyle = styles.id(MarkdownStyle.TABLE);
        if (tableStyle != null) {
            table.setStyleID(tableStyle);
        }
        MarkdownTables.fill(table, block, styles, notes);
    }
}
