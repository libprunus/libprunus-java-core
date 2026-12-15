package org.libprunus.document.spreadsheet;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.FillFormula;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Input;
import org.libprunus.document.spreadsheet.WorkbookChange.Applied;
import org.libprunus.document.spreadsheet.WorkbookChange.Context;
import org.libprunus.document.spreadsheet.WorkbookChange.Touch;

final class WorkbookFormulaFill {
    private static final int ELEMENT_BYTES = "<c r=\"\"><f></f></c>".length();
    private static final int MINIMUM_ADDRESS_BYTES = "A1".length();

    private WorkbookFormulaFill() {}

    static Applied apply(Context context, FillFormula command) throws Rejected, WorkbookCellFailure {
        var book = context.xml();
        int ordinal = context.ordinal(command.range().sheet());
        var sheet = book.getSheetAt(ordinal);
        context.requireWritable(sheet);
        var area = context.area(command.range().area());
        long cells = Math.multiplyExact(
                1L + area.getLastRow() - area.getFirstRow(), 1L + area.getLastColumn() - area.getFirstColumn());
        checkSize(context, Math.multiplyExact(cells, ELEMENT_BYTES + MINIMUM_ADDRESS_BYTES));
        var origin = new CellAddress(area.getFirstRow(), area.getFirstColumn());
        WorkbookFormulaCopy formulas;
        try {
            formulas = new WorkbookFormulaCopy(sheet, origin, command.formula());
        } catch (Rejected failure) {
            throw WorkbookCellFailure.submitted(
                    failure, sheet.getSheetName(), origin.formatAsString(), command.formula());
        }
        var plan = new Plan(context, sheet, area, formulas);
        plan.traverse(Pass.PREFLIGHT);
        plan.traverse(Pass.WRITE);
        plan.traverse(Pass.VERIFY);
        WorkbookChanges.forceRecalculation(book);
        return Applied.of(
                        EnumSet.of(Touch.CALC_CHAIN, Touch.WORKBOOK),
                        Set.of(ordinal),
                        List.of(sheet.getSheetName() + "!" + area.formatAsString()))
                .withFormula();
    }

    private static void checkSize(Context context, long bytes) throws Rejected {
        if (bytes > context.request.source().limits().inspection().maximumExpandedBytes()) {
            throw new Rejected(Reason.EXPANDED_BYTES);
        }
        if (bytes > context.request.memoryThreshold()) throw new Rejected(Reason.EVENT_READ_ONLY);
    }

    private static long escapedBytes(String expression) {
        long bytes = expression.getBytes(StandardCharsets.UTF_8).length;
        for (int index = 0; index < expression.length(); index++) {
            bytes += switch (expression.charAt(index)) {
                case '&' -> "&amp;".length() - 1;
                case '<' -> "&lt;".length() - 1;
                default -> 0;
            };
        }
        return bytes;
    }

    private enum Pass {
        PREFLIGHT,
        WRITE,
        VERIFY
    }

    private record Plan(Context context, XSSFSheet sheet, CellRangeAddress area, WorkbookFormulaCopy formulas) {
        void traverse(Pass pass) throws Rejected, WorkbookCellFailure {
            var cancelled = context.request.source().limits().cancelled();
            long bytes = 0;
            for (int row = area.getFirstRow(); row <= area.getLastRow(); row++) {
                for (int column = area.getFirstColumn(); column <= area.getLastColumn(); column++) {
                    if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
                    var at = new CellAddress(row, column);
                    Input.Formula proposed = formulas.seed();
                    try {
                        proposed = formulas.at(at);
                        switch (pass) {
                            case PREFLIGHT -> {
                                WorkbookChanges.checkFormula(sheet, at, proposed);
                                bytes = Math.addExact(
                                        bytes,
                                        ELEMENT_BYTES
                                                + at.formatAsString().length()
                                                + escapedBytes(proposed.expression()));
                            }
                            case WRITE -> {
                                var cell = WorkbookChanges.cell(sheet, row, column);
                                WorkbookChanges.writeFormula(cell, proposed);
                            }
                            case VERIFY -> {
                                var actualRow = sheet.getRow(row);
                                var actual = actualRow == null ? null : actualRow.getCell(column);
                                if (actual == null
                                        || actual.getCellType() != CellType.FORMULA
                                        || !actual.getCellFormula().equals(proposed.expression())
                                        || actual.getRawValue() != null) {
                                    throw new Rejected(Reason.SELF_CHECK);
                                }
                            }
                        }
                    } catch (Rejected failure) {
                        throw WorkbookCellFailure.submitted(
                                failure, sheet.getSheetName(), at.formatAsString(), proposed);
                    }
                    if (pass == Pass.PREFLIGHT) checkSize(context, bytes);
                }
            }
        }
    }
}
