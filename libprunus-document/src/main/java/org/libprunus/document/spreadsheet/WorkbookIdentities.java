package org.libprunus.document.spreadsheet;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.libprunus.document.OfficeDocumentEditing.Identity;
import org.libprunus.document.OfficeDocumentEditing.Index;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.OfficeIdentities.Category;
import org.libprunus.document.OfficeIdentities.Traversed;

// Slots name positions in the current workbook; handles stay with an object while its slot moves.
final class WorkbookIdentities {
    private static final String SHEET = "S";
    private static final String ROW = "R";
    private static final String COLUMN = "C";
    private static final String WORKBOOK = "W";
    private static final String NAME = "N";
    private static final String TABLE = "T";
    private static final String HANDLE_SEPARATOR = "/";
    private static final int CELL_HANDLE_PARTS = 3;

    private WorkbookIdentities() {}

    static String sheetSlot(int ordinal) {
        return OfficeIdentities.framed(SHEET, Integer.toString(ordinal));
    }

    static String rowSlot(int sheet, int row) {
        return OfficeIdentities.framed(ROW, Integer.toString(sheet), Integer.toString(row));
    }

    static String columnSlot(int sheet, int column) {
        return OfficeIdentities.framed(COLUMN, Integer.toString(sheet), Integer.toString(column));
    }

    static String workbookSlot() {
        return OfficeIdentities.framed(WORKBOOK);
    }

    static String nameSlot(OptionalInt scope, String name) {
        return OfficeIdentities.framed(
                NAME, scope.isPresent() ? Integer.toString(scope.getAsInt()) : "", name.toLowerCase(Locale.ROOT));
    }

    static String tableSlot(int sheet, int ordinal) {
        return OfficeIdentities.framed(TABLE, Integer.toString(sheet), Integer.toString(ordinal));
    }

    static List<String> parts(String slot) {
        var parts = new ArrayList<String>();
        int position = 0;
        while (position < slot.length()) {
            int colon = slot.indexOf(':', position);
            int length = Integer.parseInt(slot.substring(position, colon));
            parts.add(slot.substring(colon + 1, colon + 1 + length));
            position = colon + 1 + length;
        }
        return parts;
    }

    private static Category category(String slot) {
        return switch (parts(slot).get(0)) {
            case SHEET -> Category.SHEET;
            case ROW -> Category.ROW;
            case COLUMN -> Category.COLUMN;
            default -> Category.OBJECT;
        };
    }

    interface Remap {
        Optional<String> apply(String slot);

        static Remap same() {
            return Optional::of;
        }
    }

    record Coordinate(int sheet, int row, int column) {}

    // Where a slot goes after sheets are added, removed or reordered.
    static Remap sheets(java.util.function.IntFunction<OptionalInt> ordinals) {
        return slot -> {
            var parts = parts(slot);
            switch (parts.get(0)) {
                case SHEET, ROW, COLUMN, TABLE -> {
                    OptionalInt moved = ordinals.apply(Integer.parseInt(parts.get(1)));
                    if (moved.isEmpty()) return Optional.empty();
                    var rewritten = new ArrayList<>(parts);
                    rewritten.set(1, Integer.toString(moved.getAsInt()));
                    return Optional.of(OfficeIdentities.framed(rewritten.toArray(String[]::new)));
                }
                case NAME -> {
                    if (parts.get(1).isEmpty()) return Optional.of(slot);
                    OptionalInt moved = ordinals.apply(Integer.parseInt(parts.get(1)));
                    if (moved.isEmpty()) return Optional.empty();
                    return Optional.of(
                            OfficeIdentities.framed(parts.get(0), Integer.toString(moved.getAsInt()), parts.get(2)));
                }
                default -> {
                    return Optional.of(slot);
                }
            }
        };
    }

    // Rows or columns at or after the edit move; deleted ones retire.
    static Remap lines(int sheet, boolean rows, java.util.function.IntFunction<OptionalInt> positions) {
        String kind = rows ? ROW : COLUMN;
        return slot -> {
            var parts = parts(slot);
            if (!parts.get(0).equals(kind) || Integer.parseInt(parts.get(1)) != sheet) return Optional.of(slot);
            OptionalInt moved = positions.apply(Integer.parseInt(parts.get(2)));
            if (moved.isEmpty()) return Optional.empty();
            return Optional.of(rows ? rowSlot(sheet, moved.getAsInt()) : columnSlot(sheet, moved.getAsInt()));
        };
    }

    record Resolved(Index index, Map<String, String> handles, Map<String, String> slots) {
        String handle(String slot) {
            String found = handles.get(slot);
            if (found == null) throw new IllegalStateException("unresolved slot");
            return found;
        }

        String cell(int sheet, int row, int column) {
            return handle(sheetSlot(sheet))
                    + HANDLE_SEPARATOR
                    + handle(rowSlot(sheet, row))
                    + HANDLE_SEPARATOR
                    + handle(columnSlot(sheet, column));
        }

        Optional<Coordinate> coordinate(String cellHandle) {
            String[] pieces = cellHandle.split(HANDLE_SEPARATOR, -1);
            if (pieces.length != CELL_HANDLE_PARTS) return Optional.empty();
            String sheet = slots.get(pieces[0]);
            String row = slots.get(pieces[1]);
            String column = slots.get(pieces[2]);
            if (sheet == null || row == null || column == null) return Optional.empty();
            var sheetParts = parts(sheet);
            var rowParts = parts(row);
            var columnParts = parts(column);
            if (!sheetParts.get(0).equals(SHEET)
                    || !rowParts.get(0).equals(ROW)
                    || !columnParts.get(0).equals(COLUMN)
                    || !sheetParts.get(1).equals(rowParts.get(1))
                    || !sheetParts.get(1).equals(columnParts.get(1))) {
                return Optional.empty();
            }
            return Optional.of(new Coordinate(
                    Integer.parseInt(sheetParts.get(1)),
                    Integer.parseInt(rowParts.get(2)),
                    Integer.parseInt(columnParts.get(2))));
        }

        OptionalInt sheet(String handle) {
            String slot = slots.get(handle);
            if (slot == null) return OptionalInt.empty();
            var parts = parts(slot);
            return parts.get(0).equals(SHEET) ? OptionalInt.of(Integer.parseInt(parts.get(1))) : OptionalInt.empty();
        }

        OptionalInt row(String handle) {
            return line(handle, ROW);
        }

        OptionalInt column(String handle) {
            return line(handle, COLUMN);
        }

        private OptionalInt line(String handle, String kind) {
            String slot = slots.get(handle);
            if (slot == null) return OptionalInt.empty();
            var parts = parts(slot);
            return parts.get(0).equals(kind) ? OptionalInt.of(Integer.parseInt(parts.get(2))) : OptionalInt.empty();
        }
    }

    // Carries every surviving node to its new slot and gives each slot in `needed` that has none a new handle.
    static Resolved resolve(Index previous, Remap remap, Collection<String> needed) {
        var traversal = new ArrayList<Traversed>();
        var present = new LinkedHashSet<String>();
        for (Identity node : previous.nodes()) {
            Optional<String> moved = remap.apply(node.slot());
            if (moved.isEmpty()) continue;
            traversal.add(new Traversed(category(moved.get()), moved.get(), Optional.of(node.slot())));
            present.add(moved.get());
        }
        for (String slot : needed) {
            if (present.add(slot)) traversal.add(new Traversed(category(slot), slot, Optional.empty()));
        }
        Index assigned = OfficeIdentities.assign(previous, traversal);
        var handles = new HashMap<String, String>();
        var slots = new HashMap<String, String>();
        for (Identity node : assigned.nodes()) {
            handles.put(node.slot(), node.handle());
            slots.put(node.handle(), node.slot());
        }
        return new Resolved(assigned, Map.copyOf(handles), Map.copyOf(slots));
    }

    // The slots of a cell, in the order handles are composed.
    static List<String> cellSlots(int sheet, int row, int column) {
        return List.of(sheetSlot(sheet), rowSlot(sheet, row), columnSlot(sheet, column));
    }
}
