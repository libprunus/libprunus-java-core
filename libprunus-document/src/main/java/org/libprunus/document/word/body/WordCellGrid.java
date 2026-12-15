package org.libprunus.document.word.body;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.libprunus.document.word.body.WordTableVisibility.Cell;
import org.libprunus.document.word.body.WordTableVisibility.Row;

final class WordCellGrid {
    enum Merge {
        NONE,
        START,
        CONTINUE;

        static Merge read(String value) {
            return switch (value) {
                case "restart" -> START;
                case "", "continue" -> CONTINUE;
                default -> throw BodyTraversal.undetermined();
            };
        }
    }

    static final class Region {
        final int top;
        final int left;
        final int right;
        int bottom;
        boolean certain;

        Region(int row, int left, int right, boolean certain) {
            this.top = row;
            this.bottom = row;
            this.left = left;
            this.right = right;
            this.certain = certain;
        }
    }

    private WordCellGrid() {}

    static void resolve(List<Row> rows, BodyTraversal traversal) {
        Map<Integer, Region> above = Map.of();
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            var continuing = new HashMap<Integer, Region>();
            int column = row.before;
            int first = 0;
            while (first < row.cells.size()) {
                traversal.checkpoint();
                Cell cell = row.cells.get(first);
                int end = first + 1;
                int right = column + cell.span;
                boolean certain = cell.horizontal != Merge.CONTINUE;
                while (end < row.cells.size() && row.cells.get(end).horizontal == Merge.CONTINUE) {
                    traversal.checkpoint();
                    var continuation = row.cells.get(end++);
                    certain &= cell.horizontal == Merge.START && continuation.vertical == cell.vertical;
                    right += continuation.span;
                }
                if (cell.horizontal != Merge.NONE || cell.vertical != Merge.NONE || end > first + 1) {
                    Region region = cell.vertical == Merge.CONTINUE ? above.get(column) : null;
                    if (region == null || region.right != right) {
                        region = new Region(index, column, right, certain && cell.vertical != Merge.CONTINUE);
                    } else {
                        region.bottom = index;
                        region.certain &= certain;
                    }
                    if (cell.vertical != Merge.NONE) continuing.put(column, region);
                    for (int i = first; i < end; i++) row.cells.get(i).merged = region;
                }
                column = right;
                first = end;
            }
            above = continuing;
        }
    }
}
