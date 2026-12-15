package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.apache.poi.hssf.record.RecalcIdRecord;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Anchor;
import org.libprunus.document.OfficeDocumentEditing.Edit;
import org.libprunus.document.OfficeDocumentEditing.Index;
import org.libprunus.document.OfficeDocumentEditing.Position;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeDocumentEditing.Saved;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.OfficeSemanticChanges;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Calculate;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Cell;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Changed;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Detail;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Modification;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Modified;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Origin;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Trial;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Unchanged;
import org.libprunus.document.spreadsheet.WorkbookChange.Applied;
import org.libprunus.document.spreadsheet.WorkbookChange.Calculated;
import org.libprunus.document.spreadsheet.WorkbookIdentities.Remap;
import org.libprunus.document.spreadsheet.WorkbookIdentities.Resolved;

// One command applied to a private copy, checked against the guard, saved with a predicted delta and verified.
final class WorkbookModifying {
    private WorkbookModifying() {}

    static Modified modify(Modification request, OutputStream output) throws IOException {
        try (OfficeDocumentEditing file = OfficeDocumentEditing.open(request.source())) {
            return run(file, request, output);
        } catch (WorkbookCellFailure failure) {
            return new Unchanged(failure.refusal(), Optional.of(failure.cell()));
        } catch (Rejected rejected) {
            return new Unchanged(rejected.refusal(), Optional.empty());
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            return new Unchanged(new Refusal(Reason.FORMAT), Optional.empty());
        }
    }

    static Modified run(OfficeDocumentEditing file, Modification request, OutputStream output) throws IOException {
        if (request.source().format().word()) throw new Rejected(Reason.FORMAT);
        file.requireEditable(request.source().format());
        if (file.info().expandedBytes() > request.memoryThreshold()) throw new Rejected(Reason.EVENT_READ_ONLY);
        try (Workbook book = WorkbookChanges.open(file)) {
            return run(file, request, output, book);
        }
    }

    private static Modified run(OfficeDocumentEditing file, Modification request, OutputStream output, Workbook book)
            throws IOException {
        var values = new CellValues();
        var before = WorkbookSnapshots.collect(book, values);
        Index index = request.context().index();
        boolean first = index.equals(OfficeDocumentEditing.initial())
                && request.context().revision() == 0;
        if (first) {
            index = WorkbookIdentities.resolve(index, Remap.same(), WorkbookSnapshots.slots(before))
                    .index();
        }
        Resolved existing = WorkbookIdentities.resolve(index, Remap.same(), List.of());
        var names = new ArrayList<String>();
        for (int ordinal = 0; ordinal < book.getNumberOfSheets(); ordinal++) names.add(book.getSheetName(ordinal));
        var change = new WorkbookChange.Context(book, values, new WorkbookSheets(names, index), request);
        var cancelled = request.source().limits().cancelled();
        long workingRevision = request.context().revision();
        var conflict = new WorkbookAnchors(book, existing, workingRevision, cancelled).conflict(file, change);
        if (conflict.isPresent()) return conflict.get();
        Applied applied = WorkbookChanges.apply(change, request.command());
        if (request.command() instanceof Calculate calculate && !calculate.writeBack()) {
            return trial(file, book, applied, index);
        }
        var after = WorkbookSnapshots.collect(book, new CellValues());
        Resolved resolved = WorkbookIdentities.resolve(index, applied.remap(), WorkbookSnapshots.slots(after));
        var expected = WorkbookSnapshots.keyed(after, resolved);
        var current = new WorkbookAnchors(book, resolved, workingRevision + 1, cancelled)
                .contents(request.guard().positions());
        var positions = new ArrayList<Position>();
        for (Position position : request.guard().positions()) {
            String actual = current.get(position.handle());
            if (actual != null) positions.add(new Position(position.handle(), actual));
        }
        var delta = WorkbookDeltas.predict(file, book, applied, request.source().limits());
        OfficeDocumentEditing.Serialization serialization =
                request.source().format() == OfficeDocumentEditing.Format.XLS
                        ? book::write
                        : sink -> OfficeDocumentEditing.writePackage(book::write, sink);
        var revision = file.save(
                serialization,
                candidate -> {
                    if (candidate.info().expandedBytes() > request.memoryThreshold()) {
                        throw new Rejected(Reason.EVENT_READ_ONLY);
                    }
                    try (Workbook verified = WorkbookChanges.open(candidate)) {
                        if (applied.formulaWritten() && !recalculates(verified)) {
                            throw new Rejected(Reason.SELF_CHECK);
                        }
                        return WorkbookSnapshots.keyed(WorkbookSnapshots.collect(verified, new CellValues()), resolved);
                    }
                },
                expected,
                delta,
                output);
        var baseline = first
                ? new OfficeSemanticChanges(WorkbookSnapshots.keyed(before, existing))
                : request.context().baseline();
        var changes = baseline.sinceOpen(expected);
        var saved = new Saved(revision, changes, applied.synchronizedRanges(), applied.unsynchronizedRanges());
        var immediate = workingRevision == 0
                ? changes
                : new OfficeSemanticChanges(WorkbookSnapshots.keyed(before, existing)).sinceOpen(expected);
        return new Changed(new Edit(saved, resolved.index(), positions), immediate);
    }

    private static boolean recalculates(Workbook book) {
        if (book instanceof XSSFWorkbook xml) return xml.getForceFormulaRecalculation();
        // The binary getter reports a nonzero engine ID, while the setter requests recalculation with zero.
        var record = ((HSSFWorkbook) book).getWorkbook().findFirstRecordBySid(RecalcIdRecord.sid);
        return record instanceof RecalcIdRecord recalc && recalc.getEngineId() == 0;
    }

    private static Modified trial(OfficeDocumentEditing file, Workbook book, Applied applied, Index index) {
        var needed = new ArrayList<String>();
        for (Calculated item : applied.trial()) {
            needed.addAll(WorkbookIdentities.cellSlots(
                    item.sheet(), item.address().getRow(), item.address().getColumn()));
        }
        Resolved resolved = WorkbookIdentities.resolve(index, Remap.same(), needed);
        var details = new ArrayList<Detail>();
        for (Calculated item : applied.trial()) {
            String handle = resolved.cell(
                    item.sheet(), item.address().getRow(), item.address().getColumn());
            String address = item.address().formatAsString();
            String expected = OfficeIdentities.framed(
                    item.value().kind().name(),
                    item.value().raw(),
                    item.formula().orElse(""),
                    Origin.CALCULATED.name());
            details.add(new Detail(
                    new Position(handle, expected),
                    book.getSheetName(item.sheet()),
                    address,
                    new Cell(
                            new Anchor(address, file.revision().digest(), expected),
                            item.value(),
                            Origin.CALCULATED,
                            item.formula(),
                            Optional.empty()),
                    List.of(),
                    List.of()));
        }
        return new Trial(details);
    }
}
