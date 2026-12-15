package org.libprunus.document.spreadsheet;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.apache.poi.ss.formula.FormulaParseException;
import org.apache.poi.ss.formula.FormulaParser;
import org.apache.poi.ss.formula.FormulaType;
import org.apache.poi.ss.formula.eval.NotImplementedException;
import org.apache.poi.ss.formula.ptg.Pxg;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.CellValue;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFEvaluationWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Calculate;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Kind;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Value;
import org.libprunus.document.spreadsheet.WorkbookChange.Applied;
import org.libprunus.document.spreadsheet.WorkbookChange.Calculated;
import org.libprunus.document.spreadsheet.WorkbookChange.Context;
import org.libprunus.document.spreadsheet.WorkbookChange.Touch;

// Evaluation of formulas in a range, either as a trial that changes nothing or written back as cached results.
final class WorkbookCalculation {
    private WorkbookCalculation() {}

    static Applied calculate(Context context, Calculate command) throws Rejected, WorkbookCellFailure {
        XSSFWorkbook xml = context.xml();
        int ordinal = context.ordinal(command.range().sheet());
        Sheet sheet = xml.getSheetAt(ordinal);
        var range = context.area(command.range().area());
        var evaluator = xml.getCreationHelper().createFormulaEvaluator();
        var trial = new ArrayList<Calculated>();
        var written = new ArrayList<CellRangeAddress>();
        if (command.writeBack()) context.requireWritable(sheet);
        var parsingWorkbook = XSSFEvaluationWorkbook.create(xml);
        for (Row row : sheet) {
            if (row.getRowNum() < range.getFirstRow() || row.getRowNum() > range.getLastRow()) continue;
            int first = -1;
            int last = -1;
            for (Cell cell : row) {
                if (cell.getCellType() != CellType.FORMULA || !range.isInRange(cell)) continue;
                if (context.request.source().limits().cancelled().getAsBoolean()) throw new Rejected(Reason.CANCELLED);
                var observed = WorkbookCellFailure.observed(cell, context.values);
                try {
                    requireInternal(parsingWorkbook, cell, ordinal);
                    if (command.writeBack()) {
                        evaluator.evaluateFormulaCell(cell);
                        if (first >= 0 && cell.getColumnIndex() != last + 1) {
                            appendWrittenRun(written, row.getRowNum(), first, last);
                            first = -1;
                        }
                        if (first < 0) first = cell.getColumnIndex();
                        last = cell.getColumnIndex();
                    } else {
                        var result = evaluator.evaluate(cell);
                        trial.add(new Calculated(
                                ordinal,
                                cell.getAddress(),
                                value(context, result),
                                Optional.of(cell.getCellFormula())));
                    }
                } catch (Rejected failure) {
                    throw new WorkbookCellFailure(failure, observed);
                } catch (FormulaParseException malformed) {
                    throw new WorkbookCellFailure(new Rejected(Reason.FORMULA), observed);
                } catch (NotImplementedException unsupported) {
                    throw new WorkbookCellFailure(new Rejected(Reason.UNSUPPORTED_DEPENDENCY), observed);
                } catch (IllegalArgumentException | IllegalStateException malformed) {
                    throw new WorkbookCellFailure(new Rejected(Reason.FORMAT), observed);
                }
            }
            if (first >= 0) appendWrittenRun(written, row.getRowNum(), first, last);
        }
        Set<Touch> touches = command.writeBack() ? EnumSet.of(Touch.CALC_CHAIN) : EnumSet.noneOf(Touch.class);
        Set<Integer> overlay = command.writeBack() ? Set.of(ordinal) : Set.of();
        Applied applied = Applied.of(
                touches,
                overlay,
                written.stream()
                        .map(area -> sheet.getSheetName() + "!" + area.formatAsString())
                        .toList());
        return new Applied(
                applied.remap(),
                applied.touches(),
                applied.overlaySheets(),
                applied.synchronizedRanges(),
                applied.unsynchronizedRanges(),
                false,
                trial);
    }

    private static void appendWrittenRun(List<CellRangeAddress> written, int row, int first, int last) {
        if (!written.isEmpty()) {
            var previous = written.getLast();
            if (previous.getLastRow() + 1 == row
                    && previous.getFirstColumn() == first
                    && previous.getLastColumn() == last) {
                previous.setLastRow(row);
                return;
            }
        }
        written.add(new CellRangeAddress(row, row, first, last));
    }

    private static void requireInternal(XSSFEvaluationWorkbook parsing, Cell cell, int ordinal) throws Rejected {
        var tokens = FormulaParser.parse(cell.getCellFormula(), parsing, FormulaType.CELL, ordinal, cell.getRowIndex());
        for (var token : tokens) {
            if (token instanceof Pxg external && external.getExternalWorkbookNumber() > 0) {
                throw new Rejected(Reason.EXTERNAL_FORMULA);
            }
        }
    }

    private static Value value(Context context, CellValue result) {
        return switch (result.getCellType()) {
            case NUMERIC -> context.values.number(result.getNumberValue(), 0, null);
            case STRING -> CellValues.literal(Kind.STRING, result.getStringValue());
            case BOOLEAN -> CellValues.literal(Kind.BOOLEAN, Boolean.toString(result.getBooleanValue()));
            case ERROR -> CellValues.error(result.getErrorValue());
            case BLANK, _NONE, FORMULA -> CellValues.EMPTY;
        };
    }
}
