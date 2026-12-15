package org.libprunus.document.spreadsheet;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.formula.FormulaParseException;
import org.apache.poi.ss.formula.FormulaParser;
import org.apache.poi.ss.formula.FormulaRenderer;
import org.apache.poi.ss.formula.FormulaShifter;
import org.apache.poi.ss.formula.FormulaType;
import org.apache.poi.ss.formula.ptg.Ptg;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFEvaluationWorkbook;
import org.apache.poi.xssf.usermodel.XSSFShape;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Axis;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Movement;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDataValidation;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDataValidations;

// Plans a row or column shift before anything moves, runs the one POI shift, then restores what POI leaves alone.
final class WorkbookReferences {
    private static final Pattern CHART_REFERENCE = Pattern.compile("<(?:\\w+:)?f>([^<]*)</(?:\\w+:)?f>");

    private WorkbookReferences() {}

    record Table(int index, CellRangeAddress area) {}

    record Validation(int index, List<CellRangeAddress> regions, String first, String second) {}

    record Plan(
            int sheet,
            Axis axis,
            Movement movement,
            int at,
            int count,
            int extent,
            List<CellRangeAddress> merges,
            List<Table> tables,
            List<Validation> validations,
            List<String> formulaDigests) {}

    // Outcome of a shift: where other sheets and names changed, and the references that were adjusted.
    record Result(Set<Integer> changedSheets, boolean namesChanged, List<String> adjusted) {}

    static Optional<CellRangeAddress> moved(CellRangeAddress range, Axis axis, Movement movement, int at, int count) {
        boolean rows = axis == Axis.ROW;
        int first = rows ? range.getFirstRow() : range.getFirstColumn();
        int last = rows ? range.getLastRow() : range.getLastColumn();
        int newFirst = first;
        int newLast = last;
        if (movement == Movement.INSERT) {
            if (first >= at) {
                newFirst += count;
                newLast += count;
            } else if (last >= at) {
                newLast += count;
            }
        } else {
            int deletedEnd = at + count - 1;
            if (last < at) return Optional.of(range);
            int overlap = Math.max(0, Math.min(last, deletedEnd) - Math.max(first, at) + 1);
            int remaining = last - first + 1 - overlap;
            if (remaining <= 0) return Optional.empty();
            newFirst = first < at ? first : at;
            if (first > deletedEnd) newFirst = first - count;
            newLast = newFirst + remaining - 1;
        }
        return Optional.of(
                rows
                        ? new CellRangeAddress(newFirst, newLast, range.getFirstColumn(), range.getLastColumn())
                        : new CellRangeAddress(range.getFirstRow(), range.getLastRow(), newFirst, newLast));
    }

    private static boolean reaches(CellRangeAddress range, Axis axis, int at) {
        return (axis == Axis.ROW ? range.getLastRow() : range.getLastColumn()) >= at;
    }

    private static boolean crosses(CellRangeAddress range, Axis axis, Movement movement, int at, int count) {
        int first = axis == Axis.ROW ? range.getFirstRow() : range.getFirstColumn();
        int last = axis == Axis.ROW ? range.getLastRow() : range.getLastColumn();
        if (movement == Movement.INSERT) return first < at && last >= at;
        int deletedEnd = at + count - 1;
        boolean overlaps = first <= deletedEnd && last >= at;
        boolean inside = first >= at && last <= deletedEnd;
        return overlaps && !inside;
    }

    static Plan plan(Workbook book, int ordinal, Axis axis, Movement movement, int at, int count) throws Rejected {
        Sheet sheet = book.getSheetAt(ordinal);
        var unsupported = new ArrayList<String>();
        var merges = new ArrayList<CellRangeAddress>(sheet.getMergedRegions());
        int extent = axis == Axis.ROW ? sheet.getLastRowNum() : widest(sheet);
        for (var region : merges)
            extent = Math.max(extent, axis == Axis.ROW ? region.getLastRow() : region.getLastColumn());
        var tables = new ArrayList<Table>();
        var validations = new ArrayList<Validation>();
        if (sheet instanceof XSSFSheet xml) {
            unsupported.addAll(unsupportedObjects(book, xml, axis, movement, at, count));
            var all = xml.getTables();
            for (int index = 0; index < all.size(); index++) {
                XSSFTable table = all.get(index);
                var area = new CellRangeAddress(
                        table.getStartRowIndex(),
                        table.getEndRowIndex(),
                        table.getStartColIndex(),
                        table.getEndColIndex());
                tables.add(new Table(index, area));
                extent = Math.max(extent, axis == Axis.ROW ? area.getLastRow() : area.getLastColumn());
                boolean disturbed = movement == Movement.INSERT
                        ? crosses(area, axis, movement, at, count)
                        : area.getFirstColumn() <= at + count - 1 && area.getLastColumn() >= at;
                if (axis == Axis.COLUMN && disturbed) {
                    unsupported.add("table " + table.getName() + " " + area.formatAsString());
                }
                if (axis == Axis.ROW && movement == Movement.DELETE && coversHeader(table, area, at, count)) {
                    unsupported.add("table " + table.getName() + " header or whole body " + area.formatAsString());
                }
            }
            CTDataValidations dataValidations = xml.getCTWorksheet().getDataValidations();
            if (dataValidations != null) {
                var rules = dataValidations.getDataValidationArray();
                for (int index = 0; index < rules.length; index++) {
                    var regions = new ArrayList<CellRangeAddress>();
                    for (String piece :
                            rules[index].xgetSqref().getStringValue().trim().split("\\s+")) {
                        regions.add(CellRangeAddress.valueOf(piece));
                    }
                    for (var region : regions)
                        extent = Math.max(extent, axis == Axis.ROW ? region.getLastRow() : region.getLastColumn());
                    validations.add(new Validation(
                            index,
                            regions,
                            rules[index].isSetFormula1() ? rules[index].getFormula1() : "",
                            rules[index].isSetFormula2() ? rules[index].getFormula2() : ""));
                }
            }
        } else {
            for (var rule : sheet.getDataValidations()) {
                for (var region : rule.getRegions().getCellRangeAddresses()) {
                    if (reaches(region, axis, at)) unsupported.add("validation " + region.formatAsString());
                }
            }
        }
        if (!unsupported.isEmpty()) {
            throw new Rejected(new Refusal(Reason.UNSUPPORTED_DEPENDENCY, Optional.empty(), List.copyOf(unsupported)));
        }
        return new Plan(
                ordinal,
                axis,
                movement,
                at,
                count,
                extent,
                List.copyOf(merges),
                List.copyOf(tables),
                List.copyOf(validations),
                formulaDigests(book));
    }

    private static boolean coversHeader(XSSFTable table, CellRangeAddress area, int at, int count) {
        int headerRow = area.getFirstRow();
        int deletedEnd = at + count - 1;
        boolean header = table.getHeaderRowCount() > 0 && headerRow >= at && headerRow <= deletedEnd;
        boolean whole = area.getFirstRow() >= at && area.getLastRow() <= deletedEnd;
        return header || whole;
    }

    private static int widest(Sheet sheet) {
        int widest = 0;
        for (Row row : sheet) widest = Math.max(widest, row.getLastCellNum());
        return Math.max(0, widest - 1);
    }

    private static List<String> unsupportedObjects(
            Workbook book, XSSFSheet sheet, Axis axis, Movement movement, int at, int count) {
        var found = new ArrayList<String>();
        if (!sheet.getPivotTables().isEmpty()) found.add("pivot table on " + sheet.getSheetName());
        var arrays = new java.util.LinkedHashSet<CellRangeAddress>();
        for (Row row : sheet) {
            for (var cell : row) {
                if (cell.isPartOfArrayFormulaGroup()) arrays.add(cell.getArrayFormulaRange());
            }
        }
        for (var array : arrays) {
            if (crosses(array, axis, movement, at, count)) found.add("array formula " + array.formatAsString());
        }
        if (sheet.getCTWorksheet().isSetAutoFilter()) {
            String ref = sheet.getCTWorksheet().getAutoFilter().getRef();
            if (ref != null && reaches(CellRangeAddress.valueOf(ref), axis, at)) found.add("filter " + ref);
        }
        var own = sheet.getDrawingPatriarch();
        if (own != null) {
            for (XSSFShape shape : own.getShapes()) {
                if (shape.getAnchor() instanceof XSSFClientAnchor anchor
                        && (axis == Axis.ROW ? anchor.getRow1() : anchor.getCol1()) < at
                        && (axis == Axis.ROW ? anchor.getRow2() : anchor.getCol2()) >= at) {
                    found.add("drawing across " + axis.name().toLowerCase(Locale.ROOT) + " " + (at + 1));
                }
            }
        }
        for (Sheet other : book) {
            if (!(other instanceof XSSFSheet xml) || xml.getDrawingPatriarch() == null) continue;
            for (var chart : xml.getDrawingPatriarch().getCharts()) {
                var matcher = CHART_REFERENCE.matcher(chart.getCTChartSpace().xmlText());
                while (matcher.find()) {
                    String text = matcher.group(1);
                    try {
                        var area = new AreaReference(text, SpreadsheetVersion.EXCEL2007);
                        var cells = new CellRangeAddress(
                                area.getFirstCell().getRow(),
                                area.getLastCell().getRow(),
                                area.getFirstCell().getCol(),
                                area.getLastCell().getCol());
                        if (sheet.getSheetName().equals(area.getFirstCell().getSheetName())
                                && reaches(cells, axis, at)) {
                            found.add("chart source " + text);
                        }
                    } catch (IllegalArgumentException unparsable) {
                        found.add("chart source " + text);
                    }
                }
            }
        }
        return found;
    }

    private static List<String> formulaDigests(Workbook book) {
        var digests = new ArrayList<String>();
        for (Sheet sheet : book) {
            MessageDigest digest = digest();
            for (Row row : sheet) {
                for (var cell : row) {
                    if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA) {
                        digest.update((cell.getAddress().formatAsString() + "=" + cell.getCellFormula() + "\n")
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            }
            digests.add(HexFormat.of().formatHex(digest.digest()));
        }
        return digests;
    }

    private static String namesDigest(Workbook book) {
        MessageDigest digest = digest();
        for (var name : book.getAllNames()) {
            digest.update((name.getNameName() + "=" + name.getRefersToFormula() + "\n")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    static Result apply(Workbook book, Plan plan) throws Rejected {
        String namesBefore = namesDigest(book);
        Sheet sheet = book.getSheetAt(plan.sheet());
        boolean rows = plan.axis() == Axis.ROW;
        int at = plan.at();
        int count = plan.count();
        if (plan.movement() == Movement.INSERT) {
            if (at <= plan.extent()) {
                if (rows) {
                    sheet.shiftRows(at, plan.extent(), count);
                } else {
                    sheet.shiftColumns(at, plan.extent(), count);
                }
            }
        } else {
            clear(sheet, rows, at, count);
            if (at + count <= plan.extent()) {
                if (rows) {
                    sheet.shiftRows(at + count, plan.extent(), -count);
                } else {
                    sheet.shiftColumns(at + count, plan.extent(), -count);
                }
            }
        }
        var adjusted = new ArrayList<String>();
        restoreMerges(sheet, plan, adjusted);
        if (sheet instanceof XSSFSheet xml) {
            restoreTables(xml, plan, adjusted);
            restoreValidations(book, xml, plan, adjusted);
        }
        var after = formulaDigests(book);
        var changed = new HashSet<Integer>();
        for (int position = 0; position < after.size(); position++) {
            if (position == plan.sheet()) continue;
            if (position >= plan.formulaDigests().size()
                    || !after.get(position).equals(plan.formulaDigests().get(position))) {
                changed.add(position);
                adjusted.add("formulas on " + book.getSheetName(position));
            }
        }
        boolean namesChanged = !namesDigest(book).equals(namesBefore);
        if (namesChanged) adjusted.add("defined names");
        return new Result(Set.copyOf(changed), namesChanged, List.copyOf(adjusted));
    }

    private static void clear(Sheet sheet, boolean rows, int at, int count) {
        if (rows) {
            for (int row = at; row < at + count; row++) {
                Row existing = sheet.getRow(row);
                if (existing != null) sheet.removeRow(existing);
            }
            return;
        }
        for (Row row : sheet) {
            for (int column = at; column < at + count; column++) {
                var cell = row.getCell(column);
                if (cell != null) row.removeCell(cell);
            }
        }
    }

    private static void restoreMerges(Sheet sheet, Plan plan, List<String> adjusted) {
        var expected = new ArrayList<CellRangeAddress>();
        for (var region : plan.merges()) {
            moved(region, plan.axis(), plan.movement(), plan.at(), plan.count()).ifPresent(expected::add);
        }
        var current = new ArrayList<String>();
        for (var region : sheet.getMergedRegions()) current.add(region.formatAsString());
        var wanted = new ArrayList<String>();
        for (var region : expected) wanted.add(region.formatAsString());
        java.util.Collections.sort(current);
        java.util.Collections.sort(wanted);
        if (!current.equals(wanted)) {
            for (int index = sheet.getNumMergedRegions() - 1; index >= 0; index--) sheet.removeMergedRegion(index);
            for (var region : expected) sheet.addMergedRegion(region);
        }
        for (var region : expected) {
            if (!plan.merges().contains(region)) adjusted.add(sheet.getSheetName() + "!" + region.formatAsString());
        }
    }

    private static void restoreTables(XSSFSheet sheet, Plan plan, List<String> adjusted) {
        var tables = sheet.getTables();
        for (Table frozen : plan.tables()) {
            var expected = moved(frozen.area(), plan.axis(), plan.movement(), plan.at(), plan.count());
            if (expected.isEmpty() || frozen.index() >= tables.size()) continue;
            XSSFTable table = tables.get(frozen.index());
            var area = expected.get();
            if (area.formatAsString().equals(frozen.area().formatAsString())) continue;
            table.setArea(new AreaReference(area.formatAsString(), SpreadsheetVersion.EXCEL2007));
            adjusted.add(sheet.getSheetName() + "!" + area.formatAsString() + " (table " + table.getName() + ")");
        }
    }

    private static void restoreValidations(Workbook book, XSSFSheet sheet, Plan plan, List<String> adjusted) {
        CTDataValidations dataValidations = sheet.getCTWorksheet().getDataValidations();
        if (dataValidations == null || plan.validations().isEmpty()) return;
        int end = plan.at() + plan.count();
        FormulaShifter shifter = plan.movement() == Movement.INSERT
                ? shifter(book, plan, plan.at(), plan.extent(), plan.count())
                : shifter(book, plan, end, plan.extent(), -plan.count());
        var rules = dataValidations.getDataValidationArray();
        var removed = new ArrayList<Integer>();
        for (Validation frozen : plan.validations()) {
            if (frozen.index() >= rules.length) continue;
            CTDataValidation rule = rules[frozen.index()];
            var kept = new ArrayList<String>();
            for (var region : frozen.regions()) {
                moved(region, plan.axis(), plan.movement(), plan.at(), plan.count())
                        .ifPresent(shiftedRegion -> kept.add(shiftedRegion.formatAsString()));
            }
            if (kept.isEmpty()) {
                removed.add(frozen.index());
                continue;
            }
            String joined = String.join(" ", kept);
            if (!joined.equals(rule.xgetSqref().getStringValue())) {
                rule.xgetSqref().setStringValue(joined);
                adjusted.add(sheet.getSheetName() + "!" + joined + " (validation)");
            }
            if (rule.isSetFormula1()) rule.setFormula1(shiftFormula(book, sheet, shifter, frozen.first()));
            if (rule.isSetFormula2()) rule.setFormula2(shiftFormula(book, sheet, shifter, frozen.second()));
        }
        for (int position = removed.size() - 1; position >= 0; position--) {
            dataValidations.removeDataValidation(removed.get(position));
        }
        dataValidations.setCount(dataValidations.sizeOfDataValidationArray());
    }

    private static FormulaShifter shifter(Workbook book, Plan plan, int first, int last, int by) {
        String name = book.getSheetName(plan.sheet());
        return plan.axis() == Axis.ROW
                ? FormulaShifter.createForRowShift(plan.sheet(), name, first, last, by, SpreadsheetVersion.EXCEL2007)
                : FormulaShifter.createForColumnShift(
                        plan.sheet(), name, first, last, by, SpreadsheetVersion.EXCEL2007);
    }

    private static String shiftFormula(Workbook book, XSSFSheet sheet, FormulaShifter shifter, String formula) {
        if (formula.isEmpty() || !(book instanceof XSSFWorkbook xml)) return formula;
        var parsing = XSSFEvaluationWorkbook.create(xml);
        int index = xml.getSheetIndex(sheet);
        try {
            Ptg[] tokens = FormulaParser.parse(formula, parsing, FormulaType.CELL, index, 0);
            return shifter.adjustFormula(tokens, index) ? FormulaRenderer.toFormulaString(parsing, tokens) : formula;
        } catch (FormulaParseException unparsable) {
            return formula;
        }
    }
}
