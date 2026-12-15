package org.libprunus.document.word.markdown.content;

import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.node.Node;

final class MarkdownTables {
    private MarkdownTables() {}

    static void fill(XWPFTable table, TableBlock block, MarkdownValues values, MarkdownNotes notes) {
        XWPFTableRow tableRow = table.getRow(0);
        int columns = 0;
        for (Node section = block.getFirstChild(); section != null; section = section.getNext()) {
            for (Node row = section.getFirstChild(); row != null; row = row.getNext()) {
                if (columns == 0) {
                    columns = countCells(row);
                    for (int extra = columns - 1; extra > 0; extra--) {
                        tableRow.createCell();
                    }
                    tableRow.setRepeatHeader(true);
                } else {
                    tableRow = table.createRow();
                }
                fillRow(tableRow, row, values, notes);
            }
        }
    }

    private static void fillRow(XWPFTableRow tableRow, Node row, MarkdownValues values, MarkdownNotes notes) {
        int column = 0;
        for (Node node = row.getFirstChild();
                node != null && column < tableRow.getTableCells().size();
                node = node.getNext()) {
            TableCell cell = (TableCell) node;
            XWPFTableCell target = tableRow.getCell(column++);
            XWPFParagraph paragraph = target.getParagraphs().get(0);
            if (cell.getAlignment() != null) {
                paragraph.setAlignment(alignment(cell.getAlignment()));
            }
            if (cell.isHeader()) {
                paragraph.setStyle(values.styles().id(MarkdownStyle.TABLE_HEADER));
            }
            new MarkdownInlines(values, new MarkdownRuns.Appending(paragraph), notes).render(cell);
        }
    }

    private static ParagraphAlignment alignment(TableCell.Alignment alignment) {
        return switch (alignment) {
            case LEFT -> ParagraphAlignment.LEFT;
            case CENTER -> ParagraphAlignment.CENTER;
            case RIGHT -> ParagraphAlignment.RIGHT;
        };
    }

    private static int countCells(Node row) {
        int count = 0;
        for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNext()) {
            count++;
        }
        return count;
    }
}
