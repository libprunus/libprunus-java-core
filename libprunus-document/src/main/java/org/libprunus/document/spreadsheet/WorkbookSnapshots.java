package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import org.apache.poi.ss.usermodel.Name;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.OfficeSemanticChanges;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Kind;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Property;
import org.libprunus.document.spreadsheet.WorkbookIdentities.Resolved;
import org.libprunus.document.spreadsheet.WorkbookScan.CellFacts;
import org.libprunus.document.spreadsheet.WorkbookScan.SheetInfo;
import org.libprunus.document.spreadsheet.WorkbookScan.Visitor;

// The semantic image of a workbook, first in slot space so handles can be assigned after the whole traversal.
final class WorkbookSnapshots implements Visitor {
    record Key(List<String> slots, String attribute) {}

    private final Map<Key, String> entries = new LinkedHashMap<>();
    private int sheetOrdinal = -1;

    static Map<Key, String> collect(Workbook book, CellValues values) {
        var snapshot = new WorkbookSnapshots();
        WorkbookScan.scan(book, values, snapshot);
        snapshot.workbook(book);
        return snapshot.entries;
    }

    static Map<Key, String> collect(OfficeDocumentEditing file, BooleanSupplier cancelled, CellValues values)
            throws IOException {
        var snapshot = new WorkbookSnapshots();
        SpreadsheetEvents.read(file, cancelled, values, snapshot);
        return snapshot.entries;
    }

    static Collection<String> slots(Map<Key, String> entries) {
        var slots = new LinkedHashSet<String>();
        for (Key key : entries.keySet()) slots.addAll(key.slots());
        return slots;
    }

    static Map<String, String> keyed(Map<Key, String> entries, Resolved resolved) {
        var keyed = new LinkedHashMap<String, String>();
        for (var entry : entries.entrySet()) {
            var handles = new ArrayList<String>(entry.getKey().slots().size());
            for (String slot : entry.getKey().slots()) handles.add(resolved.handle(slot));
            keyed.put(
                    OfficeSemanticChanges.key(
                            String.join("/", handles), entry.getKey().attribute()),
                    entry.getValue());
        }
        return keyed;
    }

    private void put(String attribute, String value, String... slots) {
        entries.put(new Key(List.of(slots), attribute), value);
    }

    @Override
    public boolean wants(int ordinal, String sheetName) {
        return true;
    }

    @Override
    public void book(boolean date1904) {
        put("dateSystem", date1904 ? "1904" : "1900", WorkbookIdentities.workbookSlot());
    }

    @Override
    public void sheet(SheetInfo info) {
        sheetOrdinal = info.ordinal;
        String slot = WorkbookIdentities.sheetSlot(info.ordinal);
        put("name", info.name, slot);
        put("position", Integer.toString(info.ordinal), slot);
        put("visibility", info.visibility, slot);
        if (info.protectedSheet) put("protected", "true", slot);
        if (info.active) put("active", "true", slot);
    }

    @Override
    public void cell(CellFacts cell) {
        var slots = WorkbookIdentities.cellSlots(
                sheetOrdinal, cell.address().getRow(), cell.address().getColumn());
        String[] cellSlots = slots.toArray(String[]::new);
        if (cell.value().kind() != Kind.EMPTY || cell.formula().isPresent()) {
            put(
                    "value",
                    OfficeIdentities.framed(
                            cell.value().kind().name(), cell.value().raw()),
                    cellSlots);
        }
        if (cell.formula().isPresent()) {
            put("formula", cell.formula().get(), cellSlots);
            put(
                    "cache",
                    OfficeIdentities.framed(
                            cell.origin().name(),
                            cell.value().kind().name(),
                            cell.value().raw()),
                    cellSlots);
        }
        cell.comment().ifPresent(text -> put("comment", text, cellSlots));
        cell.author().ifPresent(author -> put("author", author, cellSlots));
        String style = cell.style().get();
        if (!style.isEmpty()) put("style", style, cellSlots);
    }

    @Override
    public void sheetEnd(SheetInfo info) {
        for (String range : info.merges) {
            var area = CellRangeAddress.valueOf(range);
            var slots = WorkbookIdentities.cellSlots(info.ordinal, area.getFirstRow(), area.getFirstColumn());
            put(
                    "merge",
                    (area.getLastRow() - area.getFirstRow() + 1) + "x"
                            + (area.getLastColumn() - area.getFirstColumn() + 1),
                    slots.toArray(String[]::new));
        }
        for (int index = 0; index < info.validations.size(); index++) {
            put("validation/" + index, info.validations.get(index), WorkbookIdentities.sheetSlot(info.ordinal));
        }
    }

    private void workbook(Workbook book) {
        String slot = WorkbookIdentities.workbookSlot();
        for (Property property : WorkbookMetadata.read(book)) {
            put("metadata/" + property.group() + "/" + property.name(), property.value(), slot);
        }
        for (Name name : book.getAllNames()) {
            OptionalInt scope = name.getSheetIndex() < 0 ? OptionalInt.empty() : OptionalInt.of(name.getSheetIndex());
            put("formula", name.getRefersToFormula(), WorkbookIdentities.nameSlot(scope, name.getNameName()));
        }
        for (int ordinal = 0; ordinal < book.getNumberOfSheets(); ordinal++) {
            if (!(book.getSheetAt(ordinal) instanceof XSSFSheet xml)) continue;
            var tables = xml.getTables();
            for (int index = 0; index < tables.size(); index++) {
                var table = tables.get(index);
                put(
                        "definition",
                        OfficeIdentities.framed(
                                table.getName(),
                                table.getDisplayName(),
                                table.getCellReferences().formatAsString()),
                        WorkbookIdentities.tableSlot(ordinal, index));
            }
        }
    }
}
