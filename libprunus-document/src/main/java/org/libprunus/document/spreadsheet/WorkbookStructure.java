package org.libprunus.document.spreadsheet;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import org.apache.poi.ss.formula.FormulaParseException;
import org.apache.poi.ss.usermodel.Name;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Axis;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.DefineName;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Entry;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Movement;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Precision;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.SheetChange;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Shift;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.TableChange;
import org.libprunus.document.spreadsheet.WorkbookChange.Applied;
import org.libprunus.document.spreadsheet.WorkbookChange.Context;
import org.libprunus.document.spreadsheet.WorkbookChange.Touch;

// Row and column shifts, sheets, defined names and tables.
final class WorkbookStructure {
    private WorkbookStructure() {}

    static Applied shift(Context context, Shift command) throws Rejected, WorkbookCellFailure {
        int ordinal = context.ordinal(command.sheet());
        Sheet sheet = context.book.getSheetAt(ordinal);
        context.requireWritable(sheet);
        boolean rows = command.axis() == Axis.ROW;
        int limit = rows
                ? context.book.getSpreadsheetVersion().getMaxRows()
                : context.book.getSpreadsheetVersion().getMaxColumns();
        if (command.count() < 1 || command.at() < 0 || (long) command.at() + command.count() > limit) {
            throw new Rejected(Reason.ADDRESS);
        }
        var plan = WorkbookReferences.plan(
                context.book, ordinal, command.axis(), command.movement(), command.at(), command.count());
        var planned = new ArrayList<WorkbookChanges.Planned>();
        if (!command.rows().isEmpty()) {
            if (!rows || command.movement() != Movement.INSERT || command.rows().size() != command.count()) {
                throw new Rejected(Reason.ADDRESS);
            }
            for (int index = 0; index < command.rows().size(); index++) {
                for (var entry : command.rows().get(index).cells()) {
                    var at = new CellAddress(command.at() + index, entry.column());
                    var item = new Entry(at.formatAsString(), entry.value());
                    planned.add(WorkbookChanges.plan(context, sheet, item, Precision.REFUSE));
                }
            }
        }
        var result = WorkbookReferences.apply(context.book, plan);
        boolean insert = command.movement() == Movement.INSERT;
        int at = command.at();
        int count = command.count();
        var remap = WorkbookIdentities.lines(ordinal, rows, position -> {
            if (insert) return OptionalInt.of(position >= at ? position + count : position);
            if (position < at) return OptionalInt.of(position);
            return position < at + count ? OptionalInt.empty() : OptionalInt.of(position - count);
        });
        for (var item : planned) WorkbookChanges.write(context, sheet, item);
        var overlay = new TreeSet<>(result.changedSheets());
        overlay.add(ordinal);
        var touches = EnumSet.of(Touch.CALC_CHAIN, Touch.WORKBOOK);
        if (context.book instanceof XSSFWorkbook) touches.add(Touch.TABLES);
        if (insert && !command.rows().isEmpty()) {
            touches.add(Touch.STRINGS);
            touches.add(Touch.STYLES);
        }
        var synchronizedRanges = new ArrayList<>(result.adjusted());
        synchronizedRanges.add(sheet.getSheetName());
        WorkbookChanges.forceRecalculation(context.book);
        return Applied.of(touches, overlay, synchronizedRanges).withRemap(remap).withFormula();
    }

    static Applied sheet(Context context, SheetChange command) throws Rejected {
        XSSFWorkbook book = context.xml();
        int count = book.getNumberOfSheets();
        var touches = EnumSet.of(Touch.WORKBOOK);
        var overlay = new TreeSet<Integer>();
        var order = new ArrayList<Integer>();
        for (int position = 0; position < count; position++) order.add(position);
        String label = "";
        switch (command.action()) {
            case ADD -> {
                String name = command.name().orElseThrow(() -> new Rejected(Reason.ADDRESS));
                try {
                    book.createSheet(name);
                } catch (IllegalArgumentException invalid) {
                    throw new Rejected(Reason.ADDRESS);
                }
                touches.add(Touch.SHEET_ADDED);
                int created = count;
                overlay.add(created);
                label = name;
                order.add(-1);
                if (command.index().isPresent()) {
                    int target = target(command.index().getAsInt(), count + 1);
                    book.setSheetOrder(name, target);
                    order = moved(order, created, target);
                    overlay.clear();
                    overlay.add(target);
                }
            }
            case DELETE -> {
                int ordinal = context.ordinal(command.sheet().orElseThrow(() -> new Rejected(Reason.ADDRESS)));
                if (count == 1) throw new Rejected(Reason.ADDRESS);
                label = book.getSheetName(ordinal);
                requireUnreferenced(book, ordinal);
                book.removeSheetAt(ordinal);
                order.remove(Integer.valueOf(ordinal));
                touches.add(Touch.SHEET_REMOVED);
                touches.add(Touch.CALC_CHAIN);
            }
            case RENAME -> {
                int ordinal = context.ordinal(command.sheet().orElseThrow(() -> new Rejected(Reason.ADDRESS)));
                String name = command.name().orElseThrow(() -> new Rejected(Reason.ADDRESS));
                label = name;
                try {
                    book.setSheetName(ordinal, name);
                } catch (IllegalArgumentException invalid) {
                    throw new Rejected(Reason.ADDRESS);
                }
                touches.add(Touch.CALC_CHAIN);
                for (int position = 0; position < count; position++) overlay.add(position);
            }
            case ORDER -> {
                int ordinal = context.ordinal(command.sheet().orElseThrow(() -> new Rejected(Reason.ADDRESS)));
                int target = target(command.index().orElseThrow(() -> new Rejected(Reason.ADDRESS)), count);
                label = book.getSheetName(ordinal);
                book.setSheetOrder(label, target);
                order = moved(order, ordinal, target);
                for (int position = 0; position < count; position++) overlay.add(position);
            }
            case HIDE -> {
                int ordinal = context.ordinal(command.sheet().orElseThrow(() -> new Rejected(Reason.ADDRESS)));
                label = book.getSheetName(ordinal);
                int visible = 0;
                for (int position = 0; position < count; position++) {
                    if (book.getSheetVisibility(position) == SheetVisibility.VISIBLE) visible++;
                }
                if (visible == 1 && book.getSheetVisibility(ordinal) == SheetVisibility.VISIBLE) {
                    throw new Rejected(Reason.ADDRESS);
                }
                book.setSheetVisibility(ordinal, SheetVisibility.HIDDEN);
            }
        }
        final var previous = List.copyOf(order);
        var remap = WorkbookIdentities.sheets(old -> {
            int position = previous.indexOf(old);
            return position < 0 ? OptionalInt.empty() : OptionalInt.of(position);
        });
        return Applied.of(touches, overlay, List.of(label)).withRemap(remap);
    }

    private static int target(int index, int size) throws Rejected {
        if (index < 0 || index >= size) throw new Rejected(Reason.ADDRESS);
        return index;
    }

    // `order` holds, for each new position, the previous ordinal that now sits there.
    private static ArrayList<Integer> moved(ArrayList<Integer> order, int from, int to) {
        var next = new ArrayList<Integer>(order);
        Integer moving = next.remove(from);
        next.add(to, moving);
        return next;
    }

    private static void requireUnreferenced(Workbook book, int ordinal) throws Rejected {
        String name = book.getSheetName(ordinal);
        String plain = name + "!";
        String quoted = "'" + name.replace("'", "''") + "'!";
        for (int position = 0; position < book.getNumberOfSheets(); position++) {
            if (position == ordinal) continue;
            for (var row : book.getSheetAt(position)) {
                for (var cell : row) {
                    if (cell.getCellType() != org.apache.poi.ss.usermodel.CellType.FORMULA) continue;
                    String formula = cell.getCellFormula();
                    if (formula.contains(plain) || formula.contains(quoted)) {
                        throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
                    }
                }
            }
        }
        for (Name defined : book.getAllNames()) {
            String formula = defined.getRefersToFormula();
            if (formula != null && (formula.contains(plain) || formula.contains(quoted))) {
                throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
            }
        }
    }

    static Applied name(Context context, DefineName command) throws Rejected {
        XSSFWorkbook book = context.xml();
        OptionalInt scope = command.scope().isEmpty()
                ? OptionalInt.empty()
                : OptionalInt.of(context.ordinal(command.scope().get()));
        Name target = null;
        for (Name existing : book.getAllNames()) {
            int existingScope = existing.getSheetIndex();
            boolean sameScope = scope.isPresent() ? existingScope == scope.getAsInt() : existingScope < 0;
            if (sameScope && existing.getNameName().equalsIgnoreCase(command.name())) target = existing;
        }
        try {
            if (target == null) {
                target = book.createName();
                target.setNameName(command.name());
                if (scope.isPresent()) target.setSheetIndex(scope.getAsInt());
            }
            target.setRefersToFormula(command.formula());
        } catch (IllegalArgumentException | FormulaParseException invalid) {
            throw new Rejected(Reason.UNMAPPED_VALUE);
        }
        return Applied.of(EnumSet.of(Touch.WORKBOOK, Touch.CALC_CHAIN), Set.of(), List.of(command.name()));
    }

    static Applied table(Context context, TableChange command) throws Rejected {
        XSSFWorkbook book = context.xml();
        int ordinal = context.ordinal(command.sheet());
        XSSFSheet sheet = book.getSheetAt(ordinal);
        context.requireWritable(sheet);
        var touches = EnumSet.of(Touch.TABLES);
        try {
            switch (command.action()) {
                case CREATE -> {
                    String area = command.area().orElseThrow(() -> new Rejected(Reason.ADDRESS));
                    context.area(area);
                    for (XSSFTable existing : sheet.getTables()) {
                        if (existing.getName().equalsIgnoreCase(command.name())) throw new Rejected(Reason.ADDRESS);
                    }
                    XSSFTable table =
                            sheet.createTable(new AreaReference(area.replace("$", ""), book.getSpreadsheetVersion()));
                    table.setName(command.name());
                    table.setDisplayName(command.name());
                    table.updateHeaders();
                    touches.add(Touch.WORKBOOK);
                }
                case RESIZE -> {
                    XSSFTable table = find(sheet, command.name());
                    String area = command.area().orElseThrow(() -> new Rejected(Reason.ADDRESS));
                    context.area(area);
                    table.setCellReferences(new AreaReference(area.replace("$", ""), book.getSpreadsheetVersion()));
                    table.updateHeaders();
                }
                case RENAME -> {
                    XSSFTable table = find(sheet, command.name());
                    String renamed = command.newName().orElseThrow(() -> new Rejected(Reason.ADDRESS));
                    requireNoStructuredReferences(book, command.name());
                    table.setName(renamed);
                    table.setDisplayName(renamed);
                }
            }
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            throw new Rejected(Reason.ADDRESS);
        }
        return Applied.of(touches, Set.of(ordinal), List.of(command.name()));
    }

    private static XSSFTable find(XSSFSheet sheet, String name) throws Rejected {
        for (XSSFTable table : sheet.getTables()) {
            if (table.getName().toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT))) return table;
        }
        throw new Rejected(Reason.ADDRESS);
    }

    private static void requireNoStructuredReferences(Workbook book, String name) throws Rejected {
        String marker = name.toLowerCase(Locale.ROOT) + "[";
        for (Sheet sheet : book) {
            for (var row : sheet) {
                for (var cell : row) {
                    if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA
                            && cell.getCellFormula().toLowerCase(Locale.ROOT).contains(marker)) {
                        throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
                    }
                }
            }
        }
    }
}
