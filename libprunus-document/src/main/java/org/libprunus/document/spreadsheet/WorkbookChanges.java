package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.apache.poi.hssf.usermodel.HSSFEvaluationWorkbook;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.formula.FormulaParseException;
import org.apache.poi.ss.formula.FormulaParser;
import org.apache.poi.ss.formula.FormulaType;
import org.apache.poi.ss.formula.ptg.Ptg;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFEvaluationWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Format;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Axis;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Calculate;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Command;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.DefineName;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Entry;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.FillFormula;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.FormatCells;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Input;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Metadata;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Note;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Precision;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Region;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.SetCells;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.SheetChange;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Shift;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.TableChange;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Validate;
import org.libprunus.document.spreadsheet.WorkbookChange.Applied;
import org.libprunus.document.spreadsheet.WorkbookChange.Context;
import org.libprunus.document.spreadsheet.WorkbookChange.Touch;
import org.libprunus.document.spreadsheet.WorkbookStyles.Patch;

// Cell content, merged regions and formatting; the other commands live beside it by responsibility.
final class WorkbookChanges {
    private WorkbookChanges() {}

    static Workbook open(OfficeDocumentEditing file) throws IOException {
        try (var input = Files.newInputStream(file.path())) {
            return file.revision().format() == Format.XLS ? new HSSFWorkbook(input) : new XSSFWorkbook(input);
        }
    }

    // XLS takes row insertion and deletion only; every other command needs the OOXML model.
    static Applied apply(Context context, Command command) throws Rejected, WorkbookCellFailure {
        boolean rowShift = command instanceof Shift shift && shift.axis() == Axis.ROW;
        if (!(context.book instanceof XSSFWorkbook) && !rowShift) throw new Rejected(Reason.FORMAT);
        return switch (command) {
            case FillFormula fill -> WorkbookFormulaFill.apply(context, fill);
            case SetCells set -> set(context, set);
            case Region region -> region(context, region);
            case Calculate calculate -> WorkbookCalculation.calculate(context, calculate);
            case FormatCells format -> format(context, format);
            case Shift shift -> WorkbookStructure.shift(context, shift);
            case SheetChange change -> WorkbookStructure.sheet(context, change);
            case DefineName name -> WorkbookStructure.name(context, name);
            case TableChange table -> WorkbookStructure.table(context, table);
            case Validate validate -> WorkbookAnnotations.validate(context, validate);
            case Note note -> WorkbookAnnotations.note(context, note);
            case Metadata metadata -> WorkbookAnnotations.metadata(context, metadata);
        };
    }

    static void forceRecalculation(Workbook book) {
        if (book instanceof XSSFWorkbook xml) {
            var ctWorkbook = xml.getCTWorkbook();
            var calculation = ctWorkbook.isSetCalcPr() ? ctWorkbook.getCalcPr() : ctWorkbook.addNewCalcPr();
            calculation.setFullCalcOnLoad(true);
        } else {
            book.setForceFormulaRecalculation(true);
        }
    }

    private static Optional<Double> serial(String iso, boolean date1904) {
        try {
            LocalDateTime when = iso.indexOf('T') < 0 ? LocalDate.parse(iso).atStartOfDay() : LocalDateTime.parse(iso);
            double serial = DateUtil.getExcelDate(when, date1904);
            return DateUtil.isValidExcelDate(serial) ? Optional.of(serial) : Optional.empty();
        } catch (DateTimeParseException | IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    static Cell cell(Sheet sheet, int row, int column) {
        Row existing = sheet.getRow(row);
        Row target = existing == null ? sheet.createRow(row) : existing;
        return target.getCell(column, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
    }

    private static Patch numberFormatPatch(String pattern) {
        return new Patch(
                Optional.of(pattern),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
    }

    static Ptg[] parseFormula(Workbook book, int ordinal, int row, String expression) throws Rejected {
        try {
            var parser = book instanceof XSSFWorkbook xml
                    ? XSSFEvaluationWorkbook.create(xml)
                    : HSSFEvaluationWorkbook.create((HSSFWorkbook) book);
            return FormulaParser.parse(expression, parser, FormulaType.CELL, ordinal, row);
        } catch (FormulaParseException | IllegalArgumentException unparsable) {
            throw new Rejected(Reason.FORMULA);
        } catch (IllegalStateException unsupported) {
            throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
        }
    }

    static void checkFormula(Sheet sheet, CellAddress at, Input.Formula formula) throws Rejected {
        var book = sheet.getWorkbook();
        parseFormula(book, book.getSheetIndex(sheet), at.getRow(), formula.expression());
        requireReplaceable(sheet, at);
    }

    private static void requireReplaceable(Sheet sheet, CellAddress at) throws Rejected {
        var row = sheet.getRow(at.getRow());
        if (row == null) return;
        var cell = row.getCell(at.getColumn());
        if (cell == null) return;
        if (cell.isPartOfArrayFormulaGroup() && cell.getArrayFormulaRange().getNumberOfCells() > 1) {
            throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
        }
    }

    static void writeFormula(Cell cell, Input.Formula formula) throws Rejected {
        try {
            // POI retains the previous value as the formula cache unless the cell is cleared.
            cell.setBlank();
            cell.setCellFormula(formula.expression());
            if (cell instanceof XSSFCell xml
                    && (!xml.getCellFormula().equals(formula.expression()) || xml.getRawValue() != null)) {
                throw new Rejected(Reason.SELF_CHECK);
            }
        } catch (FormulaParseException invalid) {
            throw new Rejected(Reason.FORMULA);
        } catch (IllegalStateException | IllegalArgumentException unsupported) {
            throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
        }
    }

    record Planned(CellAddress address, Entry entry, TableOutput.Decision decision, double serial) {
        Input input() {
            return entry.value();
        }
    }

    static Planned plan(Context context, Sheet sheet, Entry entry, Precision precision) throws WorkbookCellFailure {
        try {
            CellAddress at = context.coordinate(entry.coordinate());
            TableOutput.Decision decision = new TableOutput.Decision.Numeric(0);
            double serial = 0;
            switch (entry.value()) {
                case Input.Number number -> {
                    decision = TableOutput.decide(number.number(), precision, context.maximumExpansionCharacters);
                    if (decision instanceof TableOutput.Decision.Refused) throw new Rejected(Reason.PRECISION);
                }
                case SpreadsheetDocuments.Date date ->
                    serial = serial(date.iso(), context.values.date1904())
                            .orElseThrow(() -> new Rejected(Reason.UNMAPPED_VALUE));
                case Input.Formula expression ->
                    parseFormula(context.book, context.book.getSheetIndex(sheet), at.getRow(), expression.expression());
                case Input.Text ignored -> {}
                case Input.Flag ignored -> {}
                case Input.Empty ignored -> {}
            }
            return new Planned(at, entry, decision, serial);
        } catch (Rejected failure) {
            throw WorkbookCellFailure.submitted(failure, sheet.getSheetName(), entry.coordinate(), entry.value());
        }
    }

    static void write(Context context, Sheet sheet, Planned item) throws WorkbookCellFailure {
        try {
            Cell target = cell(sheet, item.address().getRow(), item.address().getColumn());
            if (target.getCellType() == CellType.FORMULA && !(item.input() instanceof Input.Formula)) {
                target.setBlank();
            }
            switch (item.input()) {
                case Input.Number ignored -> {
                    switch (item.decision()) {
                        case TableOutput.Decision.Numeric numeric -> target.setCellValue(numeric.value());
                        case TableOutput.Decision.ExactText text -> target.setCellValue(text.text());
                        case TableOutput.Decision.Refused refused -> throw new Rejected(Reason.PRECISION);
                    }
                }
                case Input.Text text -> target.setCellValue(text.text());
                case Input.Flag flag -> target.setCellValue(flag.value());
                case Input.Empty ignored -> target.setBlank();
                case Input.Formula expression -> writeFormula(target, expression);
                case SpreadsheetDocuments.Date date -> {
                    target.setCellValue(item.serial());
                    if (!DateUtil.isCellDateFormatted(target)) {
                        String pattern = TableOutput.midnight(date.iso())
                                ? TableOutput.DATE_PATTERN
                                : TableOutput.DATE_TIME_PATTERN;
                        target.setCellStyle(context.styles().derive(target.getCellStyle(), numberFormatPatch(pattern)));
                    }
                }
            }
        } catch (Rejected failure) {
            throw WorkbookCellFailure.submitted(
                    failure, sheet.getSheetName(), item.entry().coordinate(), item.input());
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw WorkbookCellFailure.submitted(
                    new Rejected(Reason.FORMAT),
                    sheet.getSheetName(),
                    item.entry().coordinate(),
                    item.input());
        }
    }

    private static Applied set(Context context, SetCells command) throws Rejected, WorkbookCellFailure {
        XSSFWorkbook xml = context.xml();
        int ordinal = context.ordinal(command.range().sheet());
        Sheet sheet = xml.getSheetAt(ordinal);
        context.requireWritable(sheet);
        CellRangeAddress range = context.area(command.range().area());
        var planned = new ArrayList<Planned>();
        var touches = EnumSet.of(Touch.CALC_CHAIN);
        for (Entry entry : command.cells()) {
            var item = plan(context, sheet, entry, command.precision());
            try {
                if (!range.isInRange(item.address())) throw new Rejected(Reason.ADDRESS);
                requireReplaceable(sheet, item.address());
            } catch (Rejected failure) {
                throw WorkbookCellFailure.submitted(failure, sheet.getSheetName(), entry.coordinate(), entry.value());
            }
            if (item.input() instanceof Input.Formula) touches.add(Touch.WORKBOOK);
            if (item.input() instanceof SpreadsheetDocuments.Date) touches.add(Touch.STYLES);
            if (item.input() instanceof Input.Text || item.decision() instanceof TableOutput.Decision.ExactText) {
                touches.add(Touch.STRINGS);
            }
            planned.add(item);
        }
        var written = new LinkedHashSet<String>();
        for (Planned item : planned) {
            write(context, sheet, item);
            written.add(sheet.getSheetName() + "!" + item.address().formatAsString());
        }
        Applied applied = Applied.of(touches, Set.of(ordinal), List.copyOf(written));
        if (!touches.contains(Touch.WORKBOOK)) return applied;
        forceRecalculation(xml);
        return applied.withFormula();
    }

    private static Applied region(Context context, Region command) throws Rejected, WorkbookCellFailure {
        int ordinal = context.ordinal(command.range().sheet());
        Sheet sheet = context.book.getSheetAt(ordinal);
        context.requireWritable(sheet);
        CellRangeAddress range = context.area(command.range().area());
        switch (command.action()) {
            case CLEAR -> {
                for (Row row : sheet) {
                    if (row.getRowNum() < range.getFirstRow() || row.getRowNum() > range.getLastRow()) continue;
                    for (Cell cell : row) {
                        if (cell.getColumnIndex() >= range.getFirstColumn()
                                && cell.getColumnIndex() <= range.getLastColumn()) {
                            try {
                                requireReplaceable(sheet, cell.getAddress());
                                cell.setBlank();
                            } catch (Rejected failure) {
                                throw new WorkbookCellFailure(
                                        failure, WorkbookCellFailure.observed(cell, context.values));
                            }
                        }
                    }
                }
            }
            case MERGE -> {
                if (range.getNumberOfCells() < 2) throw new Rejected(Reason.ADDRESS);
                for (CellRangeAddress existing : sheet.getMergedRegions()) {
                    if (existing.intersects(range)) throw new Rejected(Reason.ADDRESS);
                }
                sheet.addMergedRegion(range);
            }
            case SPLIT -> {
                for (int index = sheet.getNumMergedRegions() - 1; index >= 0; index--) {
                    if (sheet.getMergedRegion(index).intersects(range)) sheet.removeMergedRegion(index);
                }
            }
        }
        return Applied.of(
                EnumSet.of(Touch.CALC_CHAIN),
                Set.of(ordinal),
                List.of(sheet.getSheetName() + "!" + range.formatAsString()));
    }

    private static Applied format(Context context, FormatCells command) throws Rejected, WorkbookCellFailure {
        XSSFWorkbook xml = context.xml();
        int ordinal = context.ordinal(command.range().sheet());
        Sheet sheet = xml.getSheetAt(ordinal);
        context.requireWritable(sheet);
        CellRangeAddress range = context.area(command.range().area());
        Patch patch = Patch.of(command.patch());
        for (int row = range.getFirstRow(); row <= range.getLastRow(); row++) {
            for (int column = range.getFirstColumn(); column <= range.getLastColumn(); column++) {
                Cell cell = cell(sheet, row, column);
                try {
                    cell.setCellStyle(context.styles().derive(cell.getCellStyle(), patch));
                } catch (Rejected failure) {
                    throw new WorkbookCellFailure(failure, WorkbookCellFailure.observed(cell, context.values));
                }
            }
        }
        return Applied.of(
                EnumSet.of(Touch.STYLES),
                Set.of(ordinal),
                List.of(sheet.getSheetName() + "!" + range.formatAsString()));
    }
}
