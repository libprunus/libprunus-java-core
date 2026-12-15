package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.io.Serial;
import org.apache.poi.ss.usermodel.Cell;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Input;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.RefusedCell;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.RefusedValue;

final class WorkbookCellFailure extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final transient Refusal refusal;
    private final transient RefusedCell cell;

    WorkbookCellFailure(Rejected failure, RefusedCell cell) {
        super(failure.refusal().reason().name());
        this.refusal = failure.refusal();
        this.cell = cell;
    }

    static WorkbookCellFailure submitted(Rejected failure, String sheet, String address, Input value) {
        return new WorkbookCellFailure(failure, new RefusedCell(sheet, address, new RefusedValue.Submitted(value)));
    }

    static RefusedCell observed(Cell cell, CellValues values) {
        var facts = WorkbookScan.facts(cell.getSheet().getWorkbook(), cell, values);
        return observed(cell.getSheet().getSheetName(), facts);
    }

    static RefusedCell observed(String sheet, WorkbookScan.CellFacts facts) {
        return new RefusedCell(
                sheet,
                facts.address().formatAsString(),
                new RefusedValue.Observed(facts.value(), facts.origin(), facts.formula()));
    }

    Refusal refusal() {
        return refusal;
    }

    RefusedCell cell() {
        return cell;
    }
}
