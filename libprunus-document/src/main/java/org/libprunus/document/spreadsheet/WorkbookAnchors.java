package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Conflict;
import org.libprunus.document.OfficeDocumentEditing.Position;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Address;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Calculate;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Content;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.FillFormula;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Inspection;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Lookup;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Page;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.RefusedCell;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Region;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.RegionAction;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.SetCells;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Stale;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.View;
import org.libprunus.document.spreadsheet.WorkbookIdentities.Resolved;

final class WorkbookAnchors {
    private static final String PREFIX = "range1/";
    private final Workbook book;
    private final Resolved resolved;
    private final long revision;
    private final BooleanSupplier cancelled;
    private final CellValues values = new CellValues();

    WorkbookAnchors(Workbook book, Resolved resolved, long revision, BooleanSupplier cancelled) {
        this.book = book;
        values.date1904(WorkbookScan.date1904(book));
        this.resolved = resolved;
        this.revision = revision;
        this.cancelled = cancelled;
    }

    private record Target(int sheet, CellRangeAddress area) {
        boolean single() {
            return area.getFirstColumn() == area.getLastColumn() && area.getFirstRow() == area.getLastRow();
        }
    }

    private String handle(Target target) {
        return PREFIX + resolved.handle(WorkbookIdentities.sheetSlot(target.sheet())) + "/"
                + target.area().formatAsString();
    }

    private Optional<Target> target(String handle) {
        if (!handle.startsWith(PREFIX)) return Optional.empty();
        int separator = handle.indexOf('/', PREFIX.length());
        if (separator < 0) return Optional.empty();
        var sheet = resolved.sheet(handle.substring(PREFIX.length(), separator));
        if (sheet.isEmpty() || sheet.getAsInt() >= book.getNumberOfSheets()) return Optional.empty();
        try {
            var area = WorkbookChange.Context.area(book, handle.substring(separator + 1));
            var target = new Target(sheet.getAsInt(), area);
            return handle(target).equals(handle) ? Optional.of(target) : Optional.empty();
        } catch (Rejected invalid) {
            return Optional.empty();
        }
    }

    static CellRangeAddress single(CellAddress at) {
        return new CellRangeAddress(at.getRow(), at.getRow(), at.getColumn(), at.getColumn());
    }

    Position range(int sheet, CellRangeAddress area) throws Rejected {
        String handle = handle(new Target(sheet, area));
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
        long width = 1L + area.getLastColumn() - area.getFirstColumn();
        long height = 1L + area.getLastRow() - area.getFirstRow();
        update(
                digest,
                Long.toString(revision),
                handle,
                Integer.toString(sheet),
                Long.toString(width),
                Long.toString(height));
        if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
        if (width == 1 && height == 1) {
            var observed = facts(sheet, new CellAddress(area.getFirstRow(), area.getFirstColumn()));
            if (observed.value().kind() == SpreadsheetDocuments.Kind.EMPTY
                    && observed.formula().isEmpty()) {
                gap(digest, 0, 1);
            } else {
                update(digest, "cell", "0", SheetResults.content(observed));
            }
            return new Position(handle, HexFormat.of().formatHex(digest.digest()));
        }
        long next = 0;
        for (var row : book.getSheetAt(sheet)) {
            if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
            if (row.getRowNum() < area.getFirstRow()) continue;
            if (row.getRowNum() > area.getLastRow()) break;
            for (var cell : row) {
                if (!area.isInRange(cell) || cell.getCellType() == CellType.BLANK) continue;
                long offset = Math.addExact(
                        Math.multiplyExact(row.getRowNum() - area.getFirstRow(), width),
                        cell.getColumnIndex() - area.getFirstColumn());
                gap(digest, next, offset);
                update(
                        digest,
                        "cell",
                        Long.toString(offset),
                        SheetResults.content(WorkbookScan.facts(book, cell, values)));
                next = offset + 1;
            }
        }
        gap(digest, next, Math.multiplyExact(width, height));
        return new Position(handle, HexFormat.of().formatHex(digest.digest()));
    }

    private static void gap(MessageDigest digest, long from, long to) {
        if (from < to) update(digest, "empty", Long.toString(from), Long.toString(to - from));
    }

    private static void update(MessageDigest digest, String... parts) {
        digest.update(OfficeIdentities.framed(parts).getBytes(StandardCharsets.UTF_8));
    }

    private WorkbookScan.CellFacts facts(int sheet, CellAddress at) {
        var row = book.getSheetAt(sheet).getRow(at.getRow());
        var cell = row == null ? null : row.getCell(at.getColumn());
        return cell == null ? SheetResults.blank(at) : WorkbookScan.facts(book, cell, values);
    }

    Map<String, String> contents(List<Position> positions) throws Rejected {
        var contents = new HashMap<String, String>();
        for (var position : positions) {
            String handle = position.handle();
            if (contents.containsKey(handle)) continue;
            var rectangle = target(handle);
            if (rectangle.isPresent()) {
                var current = rectangle.get();
                contents.put(handle, range(current.sheet(), current.area()).expected());
                continue;
            }
            var coordinate = resolved.coordinate(handle);
            if (coordinate.isEmpty()) continue;
            var at = coordinate.get();
            if (at.sheet() < book.getNumberOfSheets()) {
                contents.put(handle, SheetResults.content(facts(at.sheet(), new CellAddress(at.row(), at.column()))));
            }
        }
        return contents;
    }

    Optional<Stale> conflict(OfficeDocumentEditing file, WorkbookChange.Context context) throws IOException {
        var guard = context.request.guard();
        var current = contents(guard.positions());
        var conflict = OfficeDocumentEditing.conflict(guard, revision, current);
        if (conflict.isPresent()) {
            Optional<RefusedCell> cell = Optional.empty();
            Optional<Target> page = Optional.empty();
            for (var position : guard.positions()) {
                String actual = current.get(position.handle());
                if (actual == null || actual.equals(position.expected())) continue;
                var coordinate = resolved.coordinate(position.handle());
                if (coordinate.isPresent() && cell.isEmpty()) {
                    var at = coordinate.get();
                    cell = Optional.of(observed(at.sheet(), new CellAddress(at.row(), at.column())));
                }
                var rectangle = target(position.handle());
                if (rectangle.isPresent()) {
                    var area = rectangle.get();
                    if (page.isEmpty()) page = rectangle;
                    if (area.single() && cell.isEmpty()) {
                        cell = Optional.of(observed(
                                area.sheet(),
                                new CellAddress(
                                        area.area().getFirstRow(), area.area().getFirstColumn())));
                    }
                }
            }
            return Optional.of(new Stale(
                    conflict.get(),
                    cell,
                    page.isEmpty() ? Optional.empty() : Optional.of(report(file, context, page.get()))));
        }
        var uncovered = uncovered(context, current);
        if (uncovered.isEmpty()) return Optional.empty();
        var target = uncovered.get();
        var positions = new ArrayList<>(guard.positions());
        var refreshed = report(file, context, target);
        refreshed.rangeAnchor().ifPresent(positions::add);
        return Optional.of(
                new Stale(new Conflict(revision, positions, List.of()), Optional.empty(), Optional.of(refreshed)));
    }

    private RefusedCell observed(int sheet, CellAddress at) {
        return WorkbookCellFailure.observed(book.getSheetName(sheet), facts(sheet, at));
    }

    private SpreadsheetDocuments.Report report(
            OfficeDocumentEditing file, WorkbookChange.Context context, Target target) throws IOException {
        var request = context.request;
        var lookup = new Lookup(
                View.RANGE,
                Optional.of(resolved.handle(WorkbookIdentities.sheetSlot(target.sheet()))),
                Optional.of(target.area().formatAsString()),
                Content.FORMULAS,
                new Page(0, 1),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
        var active = new OfficeDocumentEditing.Context(
                resolved.index(), revision, request.context().baseline());
        return WorkbookInspecting.report(
                file, new Inspection(request.source(), request.memoryThreshold(), active, lookup), false, book);
    }

    private Optional<Target> uncovered(WorkbookChange.Context context, Map<String, String> current) throws Rejected {
        var command = context.request.command();
        Optional<Address> destination = switch (command) {
            case FillFormula fill -> Optional.of(fill.range());
            case SetCells set -> Optional.of(set.range());
            case Region region when region.action() == RegionAction.CLEAR -> Optional.of(region.range());
            case Calculate calculate when calculate.writeBack() -> Optional.of(calculate.range());
            default -> Optional.empty();
        };
        if (destination.isEmpty()) return Optional.empty();
        context.xml();
        Address address = destination.get();
        int ordinal = context.ordinal(address.sheet());
        Sheet sheet = book.getSheetAt(ordinal);
        context.requireWritable(sheet);
        var area = context.area(address.area());
        var target = new Target(ordinal, area);
        if (current.containsKey(handle(target))) return Optional.empty();
        if (command instanceof SetCells set) {
            for (var entry : set.cells()) {
                CellAddress at;
                try {
                    at = context.coordinate(entry.coordinate());
                } catch (Rejected invalid) {
                    return Optional.empty();
                }
                if (!area.isInRange(at)) return Optional.empty();
                var row = sheet.getRow(at.getRow());
                if (row == null) continue;
                var cell = row.getCell(at.getColumn());
                if (cell != null && missing(cell, ordinal, current)) return Optional.of(target);
            }
            return Optional.empty();
        }
        for (var row : sheet) {
            if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
            if (row.getRowNum() < area.getFirstRow() || row.getRowNum() > area.getLastRow()) continue;
            for (var cell : row) {
                if (!area.isInRange(cell)) continue;
                if (command instanceof Calculate && cell.getCellType() != CellType.FORMULA) continue;
                if (missing(cell, ordinal, current)) return Optional.of(target);
            }
        }
        return Optional.empty();
    }

    private boolean missing(Cell cell, int ordinal, Map<String, String> current) {
        return cell.getCellType() != CellType.BLANK
                && !current.containsKey(resolved.cell(ordinal, cell.getRowIndex(), cell.getColumnIndex()))
                && !current.containsKey(handle(new Target(ordinal, single(cell.getAddress()))));
    }
}
