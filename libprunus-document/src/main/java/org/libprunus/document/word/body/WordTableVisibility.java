package org.libprunus.document.word.body;

import static org.libprunus.document.word.body.BodyTraversal.undetermined;
import static org.libprunus.document.word.body.BodyTraversal.unsupported;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.body.BodyTraversal.Item;

final class WordTableVisibility {
    enum Condition {
        FIRST_ROW("firstRow", "firstRow"),
        LAST_ROW("lastRow", "lastRow"),
        FIRST_COLUMN("firstCol", "firstColumn"),
        LAST_COLUMN("lastCol", "lastColumn"),
        ODD_COLUMN("band1Vert", "oddVBand"),
        EVEN_COLUMN("band2Vert", "evenVBand"),
        ODD_ROW("band1Horz", "oddHBand"),
        EVEN_ROW("band2Horz", "evenHBand"),
        TOP_LEFT("nwCell", "firstRowFirstColumn"),
        TOP_RIGHT("neCell", "firstRowLastColumn"),
        BOTTOM_LEFT("swCell", "lastRowFirstColumn"),
        BOTTOM_RIGHT("seCell", "lastRowLastColumn"),
        WHOLE("wholeTable", "");

        final String type;
        final String attribute;
        final int bit;

        Condition(String type, String attribute) {
            this.type = type;
            this.attribute = attribute;
            this.bit = 1 << ordinal();
        }

        private static final Map<String, Condition> BY_TYPE = Arrays.stream(values())
                .collect(Collectors.toUnmodifiableMap(condition -> condition.type, Function.identity()));

        static int bit(String name) {
            Condition condition = BY_TYPE.get(name);
            if (condition == null) throw undetermined();
            return condition.bit;
        }
    }

    private static final Condition[] PRIORITY = {
        Condition.BOTTOM_RIGHT,
        Condition.BOTTOM_LEFT,
        Condition.TOP_RIGHT,
        Condition.TOP_LEFT,
        Condition.LAST_COLUMN,
        Condition.FIRST_COLUMN,
        Condition.LAST_ROW,
        Condition.FIRST_ROW,
        Condition.EVEN_ROW,
        Condition.ODD_ROW,
        Condition.EVEN_COLUMN,
        Condition.ODD_COLUMN,
        Condition.WHOLE
    };

    private static final Condition[] ALL = Condition.values();

    static final class Overrides {
        int defined;
        int enabled;

        void read(Item properties) {
            if (defined != 0) throw undetermined();
            String value = properties.attribute("val");
            if (!value.isEmpty() && value.length() != 12) throw undetermined();
            for (Condition condition : ALL) {
                if (condition == Condition.WHOLE) continue;
                String flag = properties.attribute(condition.attribute);
                if (flag.isEmpty() && !value.isEmpty())
                    flag = value.substring(condition.ordinal(), condition.ordinal() + 1);
                if (!flag.isEmpty()) {
                    defined |= condition.bit;
                    if (WordEffectiveVisibility.enabled(flag)) enabled |= condition.bit;
                    else enabled &= ~condition.bit;
                }
            }
        }

        int apply(int base) {
            return base & ~defined | enabled;
        }
    }

    record Position(
            String style,
            int conditions,
            int uncertain,
            int automaticBands,
            int rowIndex,
            int columnIndex,
            int rowWidth,
            int columnWidth) {
        Position override(Overrides overrides) {
            return overrides.defined == 0
                    ? this
                    : new Position(
                            style,
                            overrides.apply(conditions),
                            uncertain & ~overrides.defined,
                            automaticBands & ~overrides.defined,
                            rowIndex,
                            columnIndex,
                            rowWidth,
                            columnWidth);
        }

        boolean toggle(int defined, int toggled, WordEffectiveVisibility.Bands inherited) {
            int row = rowIndex / (rowWidth == 0 ? inherited.rows() : rowWidth);
            int column = columnIndex / (columnWidth == 0 ? inherited.columns() : columnWidth);
            int bands = (row % 2 == 0 ? Condition.ODD_ROW.bit : Condition.EVEN_ROW.bit)
                    | (column % 2 == 0 ? Condition.ODD_COLUMN.bit : Condition.EVEN_COLUMN.bit);
            int active = conditions | (bands & automaticBands);
            int possible = 0;
            for (var condition : PRIORITY) {
                int bit = condition.bit;
                if ((defined & bit) == 0) continue;
                int value = (toggled & bit) == 0 ? 1 : 2;
                if ((uncertain & bit) != 0) {
                    possible |= value;
                } else if ((active & bit) != 0) {
                    if ((possible | value) == 3) throw undetermined();
                    return value == 2;
                }
            }
            if ((possible & 2) != 0) throw undetermined();
            return false;
        }
    }

    private final BodyTraversal traversal;
    final List<Row> rows = new ArrayList<>();
    private String style = "";
    private final Set<String> propertiesSeen = new HashSet<>();
    private int grid;
    private int width;
    private int look;
    private int rowBand;
    private int columnBand;
    private boolean hasMerges;

    WordTableVisibility(BodyTraversal traversal, Item table) {
        this.traversal = traversal;
        traversal.blocks(table, item -> {
            switch (item.name()) {
                case "tblPr" -> {
                    if (!propertiesSeen.add(item.name())) throw undetermined();
                    traversal.children(item, this::properties);
                }
                case "tblGrid" ->
                    traversal.children(item, column -> {
                        if (column.name().equals("gridCol")) grid++;
                    });
                case "tr" -> row(item);
                default -> throw unsupported();
            }
        });
        if (hasMerges) WordCellGrid.resolve(rows, traversal);
    }

    private void properties(Item property) {
        switch (property.name()) {
            case "tblStyle" -> style = once(property).attribute("val");
            case "tblStyleRowBandSize" -> rowBand = positive(once(property).attribute("val"));
            case "tblStyleColBandSize" -> columnBand = positive(once(property).attribute("val"));
            case "tblLook" -> look = look(once(property));
            default -> {}
        }
    }

    private Item once(Item property) {
        if (!propertiesSeen.add(property.name())) throw undetermined();
        return property;
    }

    private static int look(Item property) {
        String value = property.attribute("val");
        int look = 0;
        if (!value.isEmpty()) {
            if (!value.matches("[0-9A-Fa-f]{1,4}")) throw undetermined();
            look = Integer.parseInt(value, 16);
        }
        look = flag(property, "firstRow", 0x20, look);
        look = flag(property, "lastRow", 0x40, look);
        look = flag(property, "firstColumn", 0x80, look);
        look = flag(property, "lastColumn", 0x100, look);
        look = flag(property, "noHBand", 0x200, look);
        return flag(property, "noVBand", 0x400, look);
    }

    private static int flag(Item property, String name, int bit, int prior) {
        String value = property.attribute(name);
        return value.isEmpty() ? prior : WordEffectiveVisibility.enabled(value) ? prior | bit : prior & ~bit;
    }

    static int positive(String text) {
        int value = count(text);
        if (value == 0) throw undetermined();
        return value;
    }

    private static int count(String text) {
        if (text.isEmpty() || text.length() > 9) throw undetermined();
        int result = 0;
        for (int index = 0; index < text.length(); index++) {
            int digit = text.charAt(index) - '0';
            if (digit < 0 || digit > 9) throw undetermined();
            result = result * 10 + digit;
        }
        return result;
    }

    static final class Cell {
        final Item content;
        final Overrides overrides = new Overrides();
        int span = 1;
        WordCellGrid.Merge horizontal = WordCellGrid.Merge.NONE;
        WordCellGrid.Merge vertical = WordCellGrid.Merge.NONE;
        WordCellGrid.@Nullable Region merged;

        Cell(Item content) {
            this.content = content;
        }
    }

    static final class Row {
        final List<Cell> cells = new ArrayList<>();
        final Overrides overrides = new Overrides();
        int before;
        int after;
        long columns;
        boolean deleted;
    }

    private void row(Item item) {
        var row = new Row();
        List<Item> cells = new ArrayList<>();
        traversal.blocks(item, child -> {
            switch (child.name()) {
                case "trPr" ->
                    traversal.children(child, property -> {
                        switch (property.name()) {
                            case "del" -> row.deleted = true;
                            case "moveFrom", "moveTo" -> throw unsupported();
                            case "gridBefore" -> row.before = count(property.attribute("val"));
                            case "gridAfter" -> row.after = count(property.attribute("val"));
                            case "cnfStyle" -> row.overrides.read(property);
                            default -> {}
                        }
                    });
                case "tc" -> cells.add(child);
                case "tblPrEx" -> {}
                default -> throw unsupported();
            }
        });
        if (row.deleted) return;
        row.columns = (long) row.before + row.after;
        for (Item content : cells) {
            var cell = new Cell(content);
            for (var node = content.element().getFirstChild(); node != null; node = node.getNextSibling()) {
                if (!(node instanceof org.w3c.dom.Element element)
                        || !BodyTraversal.word(element.getNamespaceURI())
                        || !element.getLocalName().equals("tcPr")) continue;
                var properties = new Item(element, content.depth() + 1);
                traversal.visit(properties.depth());
                traversal.children(properties, property -> {
                    switch (property.name()) {
                        case "gridSpan" -> cell.span = positive(property.attribute("val"));
                        case "vMerge" -> cell.vertical = WordCellGrid.Merge.read(property.attribute("val"));
                        case "hMerge" -> cell.horizontal = WordCellGrid.Merge.read(property.attribute("val"));
                        case "cnfStyle" -> cell.overrides.read(property);
                        case "cellDel", "cellIns", "cellMerge" -> throw unsupported();
                        default -> {}
                    }
                });
            }
            hasMerges |= cell.horizontal != WordCellGrid.Merge.NONE || cell.vertical != WordCellGrid.Merge.NONE;
            row.columns += cell.span;
            if (row.columns > Integer.MAX_VALUE) throw undetermined();
            row.cells.add(cell);
        }
        width = Math.max(width, (int) row.columns);
        rows.add(row);
    }

    Position position(int index, Row row, int column, Cell cell) {
        int columns = grid == 0 ? width : grid;
        var merged = cell.merged;
        int lastIndex = merged == null ? index : merged.bottom;
        int lastColumn = merged == null ? column + cell.span : merged.right;
        if (merged != null) {
            index = merged.top;
            column = merged.left;
        }
        boolean firstRow = index == 0 && (look & 0x20) != 0;
        boolean lastRow = lastIndex == rows.size() - 1 && (look & 0x40) != 0;
        boolean firstCol = column == 0 && (look & 0x80) != 0;
        boolean lastCol = lastColumn == columns && (look & 0x100) != 0;
        int mask = Condition.WHOLE.bit;
        if (firstRow) mask |= Condition.FIRST_ROW.bit;
        if (lastRow) mask |= Condition.LAST_ROW.bit;
        if (firstCol) mask |= Condition.FIRST_COLUMN.bit;
        if (lastCol) mask |= Condition.LAST_COLUMN.bit;
        int automatic = 0;
        if (!firstRow && !lastRow && (look & 0x200) == 0) automatic |= Condition.ODD_ROW.bit | Condition.EVEN_ROW.bit;
        if (!firstCol && !lastCol && (look & 0x400) == 0)
            automatic |= Condition.ODD_COLUMN.bit | Condition.EVEN_COLUMN.bit;
        if (firstRow && firstCol) mask |= Condition.TOP_LEFT.bit;
        if (firstRow && lastCol) mask |= Condition.TOP_RIGHT.bit;
        if (lastRow && firstCol) mask |= Condition.BOTTOM_LEFT.bit;
        if (lastRow && lastCol) mask |= Condition.BOTTOM_RIGHT.bit;
        int uncertain = 0;
        if (merged != null && !merged.certain) uncertain = ~Condition.WHOLE.bit;
        if (row.columns != columns) {
            uncertain |= Condition.LAST_COLUMN.bit | Condition.TOP_RIGHT.bit | Condition.BOTTOM_RIGHT.bit;
        }
        return new Position(
                        style,
                        mask,
                        uncertain,
                        automatic,
                        Math.max(0, index - ((look & 0x20) == 0 ? 0 : 1)),
                        Math.max(0, column - ((look & 0x80) == 0 ? 0 : 1)),
                        rowBand,
                        columnBand)
                .override(row.overrides)
                .override(cell.overrides);
    }
}
