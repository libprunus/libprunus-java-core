package org.libprunus.document.markdown;

import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.node.Node;
import org.libprunus.document.markdown.MarkdownEmission.Control;
import org.libprunus.document.markdown.MarkdownEmission.Mode;

final class MarkdownSourceTables {
    private MarkdownSourceTables() {}

    static void render(
            MarkdownPlanBuilder builder, Node table, MarkdownOccurrence occurrence, MarkdownSourceInlines inlines) {
        builder.begin(Mode.RAW);
        builder.add(Control.ENTER_TABLE);
        boolean first = true;
        for (Node section = table.getFirstChild(); section != null; section = section.getNext()) {
            for (Node row = section.getFirstChild(); row != null; row = row.getNext()) {
                if (!first) {
                    builder.marker("\n");
                    builder.add(MarkdownVisible.HARD);
                }
                first = false;
                builder.marker("|");
                int count = 0;
                for (Node node = row.getFirstChild(); node != null; node = node.getNext()) {
                    if (count > 0) builder.add(MarkdownVisible.TAB);
                    builder.marker(" ");
                    inlines.render(node, occurrence);
                    builder.begin(Mode.RAW);
                    builder.marker(" |");
                    count++;
                }
                if (section instanceof TableHead) {
                    builder.marker("\n|");
                    for (Node node = row.getFirstChild(); node != null; node = node.getNext()) {
                        var alignment = ((TableCell) node).getAlignment();
                        builder.marker(
                                switch (alignment) {
                                    case null -> " --- |";
                                    case LEFT -> " :--- |";
                                    case CENTER -> " :---: |";
                                    case RIGHT -> " ---: |";
                                });
                    }
                }
            }
        }
        builder.add(Control.LEAVE_TABLE);
    }
}
