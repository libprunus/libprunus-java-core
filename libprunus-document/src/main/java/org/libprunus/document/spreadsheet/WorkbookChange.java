package org.libprunus.document.spreadsheet;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Modification;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Value;
import org.libprunus.document.spreadsheet.WorkbookIdentities.Remap;

// What one command did to a private workbook, in terms the saver and the identity index need.
final class WorkbookChange {
    private WorkbookChange() {}

    // The kinds of package part a command may legitimately rewrite besides the sheets it names.
    enum Touch {
        WORKBOOK,
        STYLES,
        STRINGS,
        CALC_CHAIN,
        COMMENTS,
        TABLES,
        PROPERTIES,
        SHEET_ADDED,
        SHEET_REMOVED
    }

    interface Sheets {
        OptionalInt ordinal(String reference);
    }

    record Calculated(int sheet, CellAddress address, Value value, Optional<String> formula) {}

    record Applied(
            Remap remap,
            Set<Touch> touches,
            Set<Integer> overlaySheets,
            List<String> synchronizedRanges,
            List<String> unsynchronizedRanges,
            boolean formulaWritten,
            List<Calculated> trial) {
        Applied {
            touches = Set.copyOf(touches);
            overlaySheets = Set.copyOf(overlaySheets);
            synchronizedRanges = List.copyOf(synchronizedRanges);
            unsynchronizedRanges = List.copyOf(unsynchronizedRanges);
            trial = List.copyOf(trial);
        }

        static Applied of(Set<Touch> touches, Set<Integer> overlaySheets, List<String> synchronizedRanges) {
            return new Applied(Remap.same(), touches, overlaySheets, synchronizedRanges, List.of(), false, List.of());
        }

        Applied withFormula() {
            return new Applied(remap, touches, overlaySheets, synchronizedRanges, unsynchronizedRanges, true, trial);
        }

        Applied withRemap(Remap moved) {
            return new Applied(
                    moved, touches, overlaySheets, synchronizedRanges, unsynchronizedRanges, formulaWritten, trial);
        }

        Applied withUnsynchronized(List<String> unsynchronized) {
            return new Applied(
                    remap, touches, overlaySheets, synchronizedRanges, unsynchronized, formulaWritten, trial);
        }
    }

    static final class Context {
        final Workbook book;
        final CellValues values;
        final int maximumExpansionCharacters;
        final Modification request;
        private final Sheets sheets;
        private WorkbookStyles.@Nullable Index styles;

        Context(Workbook book, CellValues values, Sheets sheets, Modification request) {
            this.book = book;
            this.values = values;
            this.sheets = sheets;
            this.maximumExpansionCharacters = request.maximumExpansionCharacters();
            this.request = request;
        }

        XSSFWorkbook xml() throws Rejected {
            if (book instanceof XSSFWorkbook xml) return xml;
            throw new Rejected(Reason.FORMAT);
        }

        int ordinal(String reference) throws Rejected {
            OptionalInt found = sheets.ordinal(reference);
            if (found.isEmpty() || found.getAsInt() >= book.getNumberOfSheets()) throw new Rejected(Reason.ADDRESS);
            return found.getAsInt();
        }

        Sheet sheet(String reference) throws Rejected {
            return book.getSheetAt(ordinal(reference));
        }

        CellRangeAddress area(String text) throws Rejected {
            return area(book, text);
        }

        static CellRangeAddress area(Workbook book, String text) throws Rejected {
            try {
                int delimiter = text.indexOf(':');
                if (delimiter < 0) {
                    requireCoordinate(book, text);
                } else {
                    requireCoordinate(book, text.substring(0, delimiter));
                    requireCoordinate(book, text.substring(delimiter + 1));
                }
                var range = CellRangeAddress.valueOf(text);
                range.validate(book.getSpreadsheetVersion());
                return range;
            } catch (IllegalArgumentException invalid) {
                throw new Rejected(Reason.ADDRESS);
            }
        }

        private static void requireCoordinate(Workbook book, String text) throws Rejected {
            if (CellReference.classifyCellReference(text, book.getSpreadsheetVersion())
                    != CellReference.NameType.CELL) {
                throw new Rejected(Reason.ADDRESS);
            }
        }

        CellAddress coordinate(String text) throws Rejected {
            try {
                requireCoordinate(book, text);
                var address = new CellAddress(text.replace("$", ""));
                if (address.getColumn() < 0
                        || address.getRow() < 0
                        || address.getRow() >= book.getSpreadsheetVersion().getMaxRows()
                        || address.getColumn() >= book.getSpreadsheetVersion().getMaxColumns()) {
                    throw new Rejected(Reason.ADDRESS);
                }
                return address;
            } catch (IllegalArgumentException invalid) {
                throw new Rejected(Reason.ADDRESS);
            }
        }

        // A protected sheet is never written, whatever else the command touches.
        void requireWritable(Sheet sheet) throws Rejected {
            if (sheet.getProtect()) throw new Rejected(Reason.PROTECTED);
        }

        WorkbookStyles.Index styles() throws Rejected {
            WorkbookStyles.Index index = styles;
            if (index == null) {
                index = new WorkbookStyles.Index(xml());
                styles = index;
            }
            return index;
        }
    }
}
