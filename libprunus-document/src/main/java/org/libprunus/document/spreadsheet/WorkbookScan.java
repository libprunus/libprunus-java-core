package org.libprunus.document.spreadsheet;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Supplier;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Kind;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Origin;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Property;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Value;

// The single cell stream both readers produce: sheets in order, cells in row-major order, nothing accumulated.
final class WorkbookScan {
    static final String BLANK_PATTERN = "General";

    private WorkbookScan() {}

    static final class SheetInfo {
        final int ordinal;
        final String name;
        String visibility = "VISIBLE";
        boolean protectedSheet;
        boolean active;
        final List<String> merges = new ArrayList<>();
        final List<String> hiddenRows = new ArrayList<>();
        final List<String> hiddenColumns = new ArrayList<>();
        final List<String> validations = new ArrayList<>();
        final List<String> tables = new ArrayList<>();

        SheetInfo(int ordinal, String name) {
            this.ordinal = ordinal;
            this.name = name;
        }
    }

    record CellFacts(
            CellAddress address,
            Value value,
            Origin origin,
            Optional<String> formula,
            Optional<String> comment,
            Optional<String> author,
            String pattern,
            Supplier<String> style,
            Supplier<List<Property>> properties) {}

    interface Visitor {
        boolean wants(int ordinal, String sheetName);

        void book(boolean date1904);

        void sheet(SheetInfo sheet);

        void cell(CellFacts cell);

        void sheetEnd(SheetInfo sheet);
    }

    static void scan(Workbook book, CellValues values, Visitor visitor) {
        values.date1904(date1904(book));
        visitor.book(values.date1904());
        int active = book.getActiveSheetIndex();
        for (int ordinal = 0; ordinal < book.getNumberOfSheets(); ordinal++) {
            Sheet sheet = book.getSheetAt(ordinal);
            if (!visitor.wants(ordinal, sheet.getSheetName())) continue;
            var info = new SheetInfo(ordinal, sheet.getSheetName());
            info.visibility = book.getSheetVisibility(ordinal).name();
            info.protectedSheet = sheet.getProtect();
            info.active = ordinal == active;
            visitor.sheet(info);
            cells(book, sheet, values, visitor);
            describe(sheet, info);
            visitor.sheetEnd(info);
        }
    }

    static boolean date1904(Workbook book) {
        if (book instanceof XSSFWorkbook xml) return xml.isDate1904();
        return book instanceof org.apache.poi.hssf.usermodel.HSSFWorkbook binary
                && binary.getWorkbook().isUsing1904DateWindowing();
    }

    private static void cells(Workbook book, Sheet sheet, CellValues values, Visitor visitor) {
        var commentOnly = new TreeMap<CellAddress, Comment>();
        for (var entry : sheet.getCellComments().entrySet()) {
            var row = sheet.getRow(entry.getKey().getRow());
            if (row == null || row.getCell(entry.getKey().getColumn()) == null) {
                commentOnly.put(entry.getKey(), entry.getValue());
            }
        }
        Iterator<Map.Entry<CellAddress, Comment>> pending =
                commentOnly.entrySet().iterator();
        Map.Entry<CellAddress, Comment> next = pending.hasNext() ? pending.next() : null;
        for (Row row : sheet) {
            while (next != null && next.getKey().getRow() < row.getRowNum()) {
                visitor.cell(blankWithComment(next.getKey(), next.getValue()));
                next = pending.hasNext() ? pending.next() : null;
            }
            for (var cell : row) {
                while (next != null
                        && next.getKey().getRow() == row.getRowNum()
                        && next.getKey().getColumn() < cell.getColumnIndex()) {
                    visitor.cell(blankWithComment(next.getKey(), next.getValue()));
                    next = pending.hasNext() ? pending.next() : null;
                }
                visitor.cell(facts(book, cell, values));
            }
        }
        while (next != null) {
            visitor.cell(blankWithComment(next.getKey(), next.getValue()));
            next = pending.hasNext() ? pending.next() : null;
        }
    }

    private static CellFacts blankWithComment(CellAddress address, Comment note) {
        return new CellFacts(
                address,
                CellValues.EMPTY,
                Origin.VALUE,
                Optional.empty(),
                Optional.ofNullable(note.getString()).map(text -> text.getString()),
                Optional.ofNullable(note.getAuthor()),
                BLANK_PATTERN,
                () -> "",
                List::of);
    }

    static CellFacts facts(Workbook book, org.apache.poi.ss.usermodel.Cell cell, CellValues values) {
        CellType type = cell.getCellType();
        Optional<String> formula = Optional.empty();
        Origin origin = Origin.VALUE;
        if (type == CellType.FORMULA) {
            formula = Optional.of(cell.getCellFormula());
            boolean cached = !(cell instanceof XSSFCell xml) || xml.getRawValue() != null;
            type = cached ? cell.getCachedFormulaResultType() : CellType._NONE;
            origin = cached ? Origin.CACHED : Origin.NO_CACHE;
        }
        var style = cell.getCellStyle();
        String pattern = style.getDataFormatString();
        Value value = switch (type) {
            case _NONE, BLANK -> CellValues.EMPTY;
            case STRING -> CellValues.literal(Kind.STRING, cell.getStringCellValue());
            case BOOLEAN -> CellValues.literal(Kind.BOOLEAN, Boolean.toString(cell.getBooleanCellValue()));
            case ERROR -> CellValues.error(cell.getErrorCellValue());
            case NUMERIC -> values.number(cell.getNumericCellValue(), style.getDataFormat(), pattern);
            case FORMULA -> throw new IllegalStateException("Invalid cached type");
        };
        Comment note = cell.getCellComment();
        Optional<String> text =
                Optional.ofNullable(note).map(item -> item.getString().getString());
        Optional<String> author = Optional.ofNullable(note).map(Comment::getAuthor);
        boolean formulaCell = formula.isPresent();
        return new CellFacts(
                cell.getAddress(),
                value,
                origin,
                formula,
                text,
                author,
                pattern == null ? BLANK_PATTERN : pattern,
                () -> style.getIndex() == 0 ? "" : WorkbookStyles.signature(book, style),
                () -> properties(book, cell, formulaCell));
    }

    private static List<Property> properties(Workbook book, org.apache.poi.ss.usermodel.Cell cell, boolean formula) {
        var properties = new ArrayList<Property>(WorkbookStyles.properties(book, cell.getCellStyle()));
        if (formula) {
            boolean array = cell.isPartOfArrayFormulaGroup();
            properties.add(new Property("cell", "formulaKind", array ? "array" : "single"));
        }
        for (var region : cell.getSheet().getMergedRegions()) {
            if (region.isInRange(cell)) {
                boolean origin =
                        region.getFirstRow() == cell.getRowIndex() && region.getFirstColumn() == cell.getColumnIndex();
                properties.add(new Property("merge", origin ? "origin" : "covered", region.formatAsString()));
            }
        }
        return properties;
    }

    private static void describe(Sheet sheet, SheetInfo info) {
        for (var region : sheet.getMergedRegions()) info.merges.add(region.formatAsString());
        int runStart = -1;
        int runEnd = -2;
        for (Row row : sheet) {
            if (!row.getZeroHeight()) continue;
            if (runStart >= 0 && row.getRowNum() == runEnd + 1) {
                runEnd = row.getRowNum();
                continue;
            }
            if (runStart >= 0) info.hiddenRows.add(range(runStart, runEnd));
            runStart = row.getRowNum();
            runEnd = runStart;
        }
        if (runStart >= 0) info.hiddenRows.add(range(runStart, runEnd));
        int widest = 0;
        for (Row row : sheet) widest = Math.max(widest, row.getLastCellNum());
        int run = -1;
        for (int column = 0; column < widest; column++) {
            if (sheet.isColumnHidden(column)) {
                if (run < 0) run = column;
            } else if (run >= 0) {
                info.hiddenColumns.add(range(run, column - 1));
                run = -1;
            }
        }
        if (run >= 0) info.hiddenColumns.add(range(run, widest - 1));
        for (var rule : sheet.getDataValidations()) {
            var ranges = new ArrayList<String>();
            for (var area : rule.getRegions().getCellRangeAddresses()) ranges.add(area.formatAsString());
            var constraint = rule.getValidationConstraint();
            info.validations.add(String.join(",", ranges)
                    + " "
                    + constraint.getValidationType()
                    + "/"
                    + constraint.getOperator()
                    + "/"
                    + constraint.getFormula1()
                    + "/"
                    + constraint.getFormula2());
        }
        if (sheet instanceof XSSFSheet xml) {
            for (var table : xml.getTables()) info.tables.add(table.getName());
        }
    }

    // Zero-based inclusive runs, spelled one-based like the addresses the callers see.
    static String range(int first, int last) {
        return (first + 1) + "-" + (last + 1);
    }
}
