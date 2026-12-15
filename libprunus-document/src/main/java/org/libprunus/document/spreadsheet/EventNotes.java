package org.libprunus.document.spreadsheet;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.apache.poi.ss.util.CellAddress;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Origin;
import org.libprunus.document.spreadsheet.WorkbookScan.CellFacts;
import org.libprunus.document.spreadsheet.WorkbookScan.Visitor;

// Comment texts matched to cell addresses, shared by both sequential readers.
final class EventNotes {
    private EventNotes() {}

    record Note(String text, String author) {}

    // Record listeners cannot throw checked exceptions, so a stop travels as this wrapper to the reader's entry.
    static final class Stopped extends RuntimeException {
        final Rejected reason;

        Stopped(Rejected reason) {
            super(reason);
            this.reason = reason;
        }
    }

    // Comment-only addresses are interleaved with the cell stream in coordinate order.
    static final class Notes {
        private final TreeMap<CellAddress, Note> pending;
        private final Visitor visitor;

        Notes(Map<CellAddress, Note> notes, Visitor visitor) {
            this.pending = new TreeMap<>(notes);
            this.visitor = visitor;
        }

        Optional<Note> take(CellAddress address) {
            while (!pending.isEmpty() && pending.firstKey().compareTo(address) < 0) emitFirst();
            return Optional.ofNullable(pending.remove(address));
        }

        void finish() {
            while (!pending.isEmpty()) emitFirst();
        }

        private void emitFirst() {
            CellAddress address = pending.firstKey();
            Note note = pending.remove(address);
            if (note == null) return;
            visitor.cell(new CellFacts(
                    address,
                    CellValues.EMPTY,
                    Origin.VALUE,
                    Optional.empty(),
                    Optional.of(note.text()),
                    Optional.of(note.author()),
                    WorkbookScan.BLANK_PATTERN,
                    () -> "",
                    List::of));
        }
    }
}
