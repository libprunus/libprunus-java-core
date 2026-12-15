package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.function.BooleanSupplier;
import org.apache.poi.ss.util.CellRangeAddress;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Content;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Csv;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.CsvReport;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.DateOutput;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Exported;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Kind;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.NotProduced;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Produced;
import org.libprunus.document.spreadsheet.WorkbookScan.CellFacts;
import org.libprunus.document.spreadsheet.WorkbookScan.SheetInfo;
import org.libprunus.document.spreadsheet.WorkbookScan.Visitor;

// A rectangle of one sheet as strict CSV, streamed record by record in either read mode.
final class WorkbookCsv {
    private WorkbookCsv() {}

    static Exported export(Csv request, OutputStream output) throws IOException {
        try (OfficeDocumentEditing file = OfficeDocumentEditing.open(request.source())) {
            if (request.source().format().word()) throw new Rejected(Reason.FORMAT);
            CellRangeAddress area;
            try {
                area = CellRangeAddress.valueOf(request.range().area().replace("$", ""));
            } catch (IllegalArgumentException invalid) {
                throw new Rejected(Reason.ADDRESS);
            }
            var exporter = new Exporter(request, area, new CsvWriter(output, request.separator()));
            BooleanSupplier cancelled = request.source().limits().cancelled();
            if (file.info().expandedBytes() > request.memoryThreshold()) {
                SpreadsheetEvents.read(file, cancelled, new CellValues(), exporter);
            } else {
                try (var book = WorkbookChanges.open(file)) {
                    WorkbookScan.scan(book, new CellValues(), exporter);
                }
            }
            if (!exporter.found) throw new Rejected(Reason.ADDRESS);
            exporter.writer.finish();
            return new Produced(
                    new CsvReport(exporter.writer.records(), exporter.width, exporter.writer.guardedFields()));
        } catch (UncheckedIOException wrapped) {
            if (wrapped.getCause() instanceof Rejected rejected) return new NotProduced(rejected.refusal());
            throw wrapped.getCause();
        } catch (Rejected rejected) {
            return new NotProduced(rejected.refusal());
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            return new NotProduced(new Refusal(Reason.FORMAT));
        }
    }

    private static final class Exporter implements Visitor {
        private final Csv request;
        private final CellRangeAddress area;
        final CsvWriter writer;
        final int width;
        private final long total;
        private long cursor;
        private boolean active;
        private boolean refused;
        boolean found;

        Exporter(Csv request, CellRangeAddress area, CsvWriter writer) {
            this.request = request;
            this.area = area;
            this.writer = writer;
            this.width = area.getLastColumn() - area.getFirstColumn() + 1;
            this.total = (long) width * (area.getLastRow() - area.getFirstRow() + 1);
        }

        @Override
        public boolean wants(int ordinal, String sheetName) {
            return !found && sheetName.equals(request.range().sheet());
        }

        @Override
        public void book(boolean date1904) {}

        @Override
        public void sheet(SheetInfo sheet) {
            found = true;
            active = true;
        }

        @Override
        public void cell(CellFacts cell) {
            if (!active || refused || !area.isInRange(cell.address())) return;
            long position = (long) (cell.address().getRow() - area.getFirstRow()) * width
                    + (cell.address().getColumn() - area.getFirstColumn());
            try {
                blanksUntil(position);
                put(cell);
            } catch (IOException failure) {
                refused = true;
                throw new UncheckedIOException(failure);
            }
        }

        @Override
        public void sheetEnd(SheetInfo sheet) {
            if (!active || refused) return;
            active = false;
            try {
                blanksUntil(total);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        private void blanksUntil(long position) throws IOException {
            while (cursor < position) field(CsvWriter.Kind.BLANK, "");
        }

        private void field(CsvWriter.Kind kind, String text) throws IOException {
            writer.field(kind, text);
            cursor++;
            if (cursor % width == 0) writer.endRecord();
        }

        private void put(CellFacts cell) throws IOException {
            var value = cell.value();
            if (value.kind() == Kind.EMPTY && cell.formula().isEmpty()) {
                field(CsvWriter.Kind.BLANK, "");
                return;
            }
            if (request.content() == Content.FORMULAS && cell.formula().isPresent()) {
                field(CsvWriter.Kind.TEXT, "=" + cell.formula().get());
                return;
            }
            String text = request.content() == Content.DISPLAY
                    ? value.display()
                    : value.kind() == Kind.DATE && request.dates() == DateOutput.ISO ? value.display() : value.raw();
            CsvWriter.Kind kind = switch (value.kind()) {
                case STRING, ERROR, INVALID_DATE -> CsvWriter.Kind.TEXT;
                case NUMBER, DATE -> CsvWriter.Kind.NUMBER;
                case BOOLEAN -> CsvWriter.Kind.BOOLEAN;
                case EMPTY -> CsvWriter.Kind.BLANK;
            };
            if ((value.kind() == Kind.NUMBER || value.kind() == Kind.DATE)
                    && text.length() > request.maximumExpansionCharacters()) {
                throw new Rejected(Reason.PRECISION);
            }
            field(kind, text);
        }
    }
}
