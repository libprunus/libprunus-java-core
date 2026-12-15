package org.libprunus.document.spreadsheet;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Bucket;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Content;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Kind;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Lookup;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Origin;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Property;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.SearchIn;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Statistics;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Value;
import org.libprunus.document.spreadsheet.WorkbookScan.CellFacts;
import org.libprunus.document.spreadsheet.WorkbookScan.SheetInfo;
import org.libprunus.document.spreadsheet.WorkbookScan.Visitor;

// The one collector behind every read view, fed by the same cell stream whichever reader produced it.
final class SheetResults implements Visitor {
    record Raw(int sheet, String sheetName, CellAddress address, CellFacts facts, List<Property> extra) {}

    record RawProfile(int sheet, String name, List<Property> properties) {}

    private record Rectangle(int firstRow, int lastRow, int firstColumn, int lastColumn) {
        long width() {
            return (long) lastColumn - firstColumn + 1;
        }

        long total() {
            return ((long) lastRow - firstRow + 1) * width();
        }

        boolean contains(CellAddress address) {
            return address.getRow() >= firstRow
                    && address.getRow() <= lastRow
                    && address.getColumn() >= firstColumn
                    && address.getColumn() <= lastColumn;
        }
    }

    private static final Rectangle NOWHERE = new Rectangle(0, -1, 0, -1);

    private final Lookup lookup;
    private final OptionalInt targetSheet;
    private final Rectangle rectangle;
    private final long windowStart;
    private final long windowEnd;
    private final List<Raw> raws = new ArrayList<>();
    private final List<RawProfile> profiles = new ArrayList<>();
    private final Map<String, Accumulator> windowed = new LinkedHashMap<>();
    private final Map<String, Integer> groupOrder = new HashMap<>();
    private final Accumulator total = new Accumulator();
    private final Map<Integer, Long> formulaBySheet = new HashMap<>();
    private SheetInfo sheet = new SheetInfo(-1, "");
    private Profile profile = new Profile();
    private boolean date1904;
    private long formulaCells;
    private long nextPosition;
    private long matches;
    private boolean more;
    private boolean groupsOverflow;
    private String rowKey = "";
    private Optional<BigDecimal> rowValue = Optional.empty();
    private boolean rowValueSkipped;
    private int currentRow = -1;

    SheetResults(Lookup lookup, OptionalInt targetSheet) {
        this.lookup = lookup;
        this.targetSheet = targetSheet;
        this.rectangle = lookup.area()
                .filter(area -> !area.isEmpty())
                .map(area -> {
                    var range = CellRangeAddress.valueOf(area);
                    return new Rectangle(
                            range.getFirstRow(), range.getLastRow(), range.getFirstColumn(), range.getLastColumn());
                })
                .orElse(NOWHERE);
        long start = Math.max(0, lookup.page().offset());
        this.windowStart = start;
        this.windowEnd = start + Math.max(0, lookup.page().count());
    }

    List<Raw> raws() {
        return List.copyOf(raws);
    }

    List<RawProfile> profiles() {
        return List.copyOf(profiles);
    }

    boolean date1904() {
        return date1904;
    }

    long formulaCells() {
        return formulaCells;
    }

    Optional<Integer> next() {
        return switch (lookup.view()) {
            case RANGE, CELL -> windowEnd < rectangle.total() ? Optional.of((int) windowEnd) : Optional.empty();
            case SEARCH -> more ? Optional.of((int) windowEnd) : Optional.empty();
            case AGGREGATE -> groupsOverflow ? Optional.of((int) windowEnd) : Optional.empty();
            case WORKBOOK, SHEET, METADATA, XML, DIFF -> Optional.empty();
        };
    }

    List<Bucket> buckets() {
        var buckets = new ArrayList<Bucket>();
        buckets.add(new Bucket(Optional.empty(), total.statistics(), total.skipped));
        boolean keyed = lookup.aggregate().isPresent()
                && lookup.aggregate().get().keyColumn().isPresent();
        if (keyed) {
            windowed.forEach((key, accumulator) ->
                    buckets.add(new Bucket(Optional.of(key), accumulator.statistics(), accumulator.skipped)));
        }
        return buckets;
    }

    @Override
    public boolean wants(int ordinal, String sheetName) {
        return switch (lookup.view()) {
            case WORKBOOK -> true;
            case SHEET, RANGE, CELL, AGGREGATE -> targetSheet.isPresent() && targetSheet.getAsInt() == ordinal;
            case SEARCH -> targetSheet.isEmpty() || targetSheet.getAsInt() == ordinal;
            case METADATA, XML, DIFF -> false;
        };
    }

    @Override
    public void book(boolean date1904) {
        this.date1904 = date1904;
    }

    @Override
    public void sheet(SheetInfo info) {
        sheet = info;
        profile = new Profile();
        nextPosition = 0;
        currentRow = -1;
        rowKey = "";
        rowValue = Optional.empty();
        rowValueSkipped = false;
    }

    @Override
    public void cell(CellFacts cell) {
        if (cell.formula().isPresent()) {
            formulaCells++;
            formulaBySheet.merge(sheet.ordinal, 1L, Long::sum);
        }
        switch (lookup.view()) {
            case WORKBOOK, SHEET -> profile.add(cell);
            case RANGE, CELL -> walk(cell);
            case SEARCH -> search(cell);
            case AGGREGATE -> aggregate(cell);
            case METADATA, XML, DIFF -> {}
        }
    }

    @Override
    public void sheetEnd(SheetInfo info) {
        switch (lookup.view()) {
            case WORKBOOK, SHEET -> profiles.add(profile.finish(info, formulaBySheet.getOrDefault(info.ordinal, 0L)));
            case RANGE, CELL -> blanksUntil(rectangle.total());
            case AGGREGATE -> finishRow();
            case SEARCH, METADATA, XML, DIFF -> {}
        }
    }

    static CellFacts blank(CellAddress address) {
        return new CellFacts(
                address,
                CellValues.EMPTY,
                Origin.VALUE,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                WorkbookScan.BLANK_PATTERN,
                () -> "",
                List::of);
    }

    private void walk(CellFacts cell) {
        if (!rectangle.contains(cell.address())) return;
        long position = (long) (cell.address().getRow() - rectangle.firstRow()) * rectangle.width()
                + (cell.address().getColumn() - rectangle.firstColumn());
        blanksUntil(position);
        if (position >= windowStart && position < windowEnd) emit(cell, List.of());
        nextPosition = position + 1;
    }

    private void blanksUntil(long position) {
        long from = Math.max(nextPosition, windowStart);
        long to = Math.min(position, windowEnd);
        for (long blank = from; blank < to; blank++) {
            int row = rectangle.firstRow() + (int) (blank / rectangle.width());
            int column = rectangle.firstColumn() + (int) (blank % rectangle.width());
            emit(blank(new CellAddress(row, column)), List.of());
        }
        nextPosition = Math.max(nextPosition, position);
    }

    private void emit(CellFacts cell, List<Property> extra) {
        raws.add(new Raw(sheet.ordinal, sheet.name, cell.address(), cell, extra));
    }

    private void search(CellFacts cell) {
        if (lookup.search().isEmpty()) return;
        var request = lookup.search().get();
        if (rectangle != NOWHERE && !rectangle.contains(cell.address())) return;
        var fields = request.fields().isEmpty() ? EnumSet.allOf(SearchIn.class) : request.fields();
        for (SearchIn field : SearchIn.values()) {
            if (!fields.contains(field)) continue;
            String text = switch (field) {
                case VALUE -> cell.value().raw();
                case DISPLAY -> cell.value().display();
                case FORMULA -> cell.formula().orElse("");
                case COMMENT -> cell.comment().orElse("");
            };
            if (!text.contains(request.text())) continue;
            long index = matches++;
            if (index >= windowEnd) {
                more = true;
            } else if (index >= windowStart) {
                emit(cell, List.of(new Property("match", "field", field.name()), new Property("match", "text", text)));
            }
        }
    }

    private void aggregate(CellFacts cell) {
        if (lookup.aggregate().isEmpty() || !rectangle.contains(cell.address())) return;
        var request = lookup.aggregate().get();
        if (currentRow != cell.address().getRow()) {
            finishRow();
            currentRow = cell.address().getRow();
        }
        int column = cell.address().getColumn() + 1;
        if (request.keyColumn().isPresent() && column == request.keyColumn().getAsInt()) {
            rowKey = cell.value().display();
        }
        if (column == request.valueColumn()) {
            Value value = cell.value();
            if (value.kind() == Kind.NUMBER) {
                rowValue = Optional.of(new BigDecimal(value.raw()));
            } else if (value.kind() != Kind.EMPTY) {
                rowValueSkipped = true;
            }
        }
    }

    private void finishRow() {
        if (lookup.aggregate().isPresent() && currentRow >= 0) {
            total.add(rowValue, rowValueSkipped);
            if (lookup.aggregate().get().keyColumn().isPresent()) {
                Integer known = groupOrder.get(rowKey);
                if (known == null) {
                    int index = groupOrder.size();
                    if (index >= windowEnd) {
                        groupsOverflow = true;
                    } else {
                        groupOrder.put(rowKey, index);
                        known = index;
                    }
                }
                if (known != null && known >= windowStart) {
                    windowed.computeIfAbsent(rowKey, ignored -> new Accumulator())
                            .add(rowValue, rowValueSkipped);
                }
            }
        }
        rowKey = "";
        rowValue = Optional.empty();
        rowValueSkipped = false;
        currentRow = -1;
    }

    static String content(CellFacts cell) {
        return OfficeIdentities.framed(
                cell.value().kind().name(),
                cell.value().raw(),
                cell.formula().orElse(""),
                cell.origin().name());
    }

    static Value projected(Value value, Content content) {
        return switch (content) {
            case VALUES, FORMULAS -> value;
            case DISPLAY -> new Value(value.kind(), value.display(), value.display());
        };
    }

    private static final class Accumulator {
        private long count;
        private long skipped;
        private BigDecimal sum = BigDecimal.ZERO;
        private Optional<BigDecimal> min = Optional.empty();
        private Optional<BigDecimal> max = Optional.empty();

        void add(Optional<BigDecimal> value, boolean skip) {
            if (skip) skipped++;
            value.ifPresent(number -> {
                count++;
                sum = sum.add(number);
                min = Optional.of(min.map(number::min).orElse(number));
                max = Optional.of(max.map(number::max).orElse(number));
            });
        }

        Statistics statistics() {
            var average = count == 0
                    ? Optional.<BigDecimal>empty()
                    : Optional.of(sum.divide(BigDecimal.valueOf(count), MathContext.DECIMAL128));
            return new Statistics(count, sum, min, max, average);
        }
    }

    // Per-sheet extents and per-column facts, never the cells themselves.
    private static final class Profile {
        private int firstDataRow = Integer.MAX_VALUE;
        private int lastDataRow = -1;
        private int firstDataColumn = Integer.MAX_VALUE;
        private int lastDataColumn = -1;
        private int firstFormatRow = Integer.MAX_VALUE;
        private int lastFormatRow = -1;
        private int firstFormatColumn = Integer.MAX_VALUE;
        private int lastFormatColumn = -1;
        private long cells;
        private long comments;
        private final TreeMap<Integer, EnumMap<Kind, Long>> kinds = new TreeMap<>();
        private final Map<Integer, Map<String, Long>> formats = new HashMap<>();

        void add(CellFacts cell) {
            int row = cell.address().getRow();
            int column = cell.address().getColumn();
            cells++;
            if (cell.comment().isPresent()) comments++;
            firstFormatRow = Math.min(firstFormatRow, row);
            lastFormatRow = Math.max(lastFormatRow, row);
            firstFormatColumn = Math.min(firstFormatColumn, column);
            lastFormatColumn = Math.max(lastFormatColumn, column);
            if (cell.value().kind() == Kind.EMPTY && cell.formula().isEmpty()) return;
            firstDataRow = Math.min(firstDataRow, row);
            lastDataRow = Math.max(lastDataRow, row);
            firstDataColumn = Math.min(firstDataColumn, column);
            lastDataColumn = Math.max(lastDataColumn, column);
            kinds.computeIfAbsent(column, ignored -> new EnumMap<>(Kind.class))
                    .merge(cell.value().kind(), 1L, Long::sum);
            formats.computeIfAbsent(column, ignored -> new LinkedHashMap<>()).merge(cell.pattern(), 1L, Long::sum);
        }

        RawProfile finish(SheetInfo info, long formulas) {
            var properties = new ArrayList<Property>();
            properties.add(new Property("sheet", "ordinal", Integer.toString(info.ordinal + 1)));
            properties.add(new Property("sheet", "visibility", info.visibility));
            properties.add(new Property("sheet", "protected", Boolean.toString(info.protectedSheet)));
            properties.add(new Property("sheet", "active", Boolean.toString(info.active)));
            properties.add(new Property("sheet", "cells", Long.toString(cells)));
            properties.add(new Property("sheet", "formulas", Long.toString(formulas)));
            properties.add(new Property("sheet", "comments", Long.toString(comments)));
            if (lastDataRow >= 0) {
                properties.add(new Property(
                        "sheet",
                        "dataExtent",
                        new CellRangeAddress(firstDataRow, lastDataRow, firstDataColumn, lastDataColumn)
                                .formatAsString()));
            }
            if (lastFormatRow >= 0) {
                properties.add(new Property(
                        "sheet",
                        "formattedExtent",
                        new CellRangeAddress(firstFormatRow, lastFormatRow, firstFormatColumn, lastFormatColumn)
                                .formatAsString()));
            }
            for (var column : kinds.entrySet()) {
                var summary = new StringBuilder();
                for (var count : column.getValue().entrySet()) {
                    summary.append(count.getKey().name().toLowerCase(Locale.ROOT))
                            .append('=')
                            .append(count.getValue())
                            .append(';');
                }
                Map<String, Long> patterns = formats.getOrDefault(column.getKey(), Map.of());
                summary.append("formats=").append(String.join("|", patterns.keySet()));
                properties.add(new Property(
                        "column", CellReference.convertNumToColString(column.getKey()), summary.toString()));
            }
            info.hiddenRows.forEach(range -> properties.add(new Property("hiddenRows", range, "")));
            info.hiddenColumns.forEach(range -> properties.add(new Property("hiddenColumns", range, "")));
            info.merges.forEach(range -> properties.add(new Property("merge", range, "")));
            info.tables.forEach(name -> properties.add(new Property("table", name, "")));
            info.validations.forEach(rule -> properties.add(new Property("validation", rule, "")));
            return new RawProfile(info.ordinal, info.name, properties);
        }
    }
}
