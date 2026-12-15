package org.libprunus.document.spreadsheet;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.libprunus.document.OfficeDocumentEditing.Index;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.spreadsheet.WorkbookChange.Sheets;

// A sheet is named either by its handle in the current index or by its name in the workbook.
final class WorkbookSheets implements Sheets {
    private final List<String> names;
    private final Map<String, String> slots = new HashMap<>();

    WorkbookSheets(List<String> names, Index index) {
        this.names = List.copyOf(names);
        slots.putAll(invert(OfficeIdentities.slotToHandle(index)));
    }

    private static Map<String, String> invert(Map<String, String> slotToHandle) {
        var handleToSlot = new HashMap<String, String>();
        slotToHandle.forEach((slot, handle) -> handleToSlot.put(handle, slot));
        return handleToSlot;
    }

    @Override
    public OptionalInt ordinal(String reference) {
        String slot = slots.get(reference);
        if (slot != null) {
            var parts = WorkbookIdentities.parts(slot);
            if (parts.get(0).equals("S")) return OptionalInt.of(Integer.parseInt(parts.get(1)));
        }
        int found = names.indexOf(reference);
        return found < 0 ? OptionalInt.empty() : OptionalInt.of(found);
    }
}
