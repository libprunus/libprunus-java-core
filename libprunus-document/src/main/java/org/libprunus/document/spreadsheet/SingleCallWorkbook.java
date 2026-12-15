package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.apache.poi.hssf.util.HSSFColor;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Context;
import org.libprunus.document.OfficeDocumentEditing.Guard;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeSemanticChanges;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Address;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Aggregate;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Axis;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Calculate;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Command;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Constraint;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Content;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Decoration;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.DefineName;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Entry;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.FormatCells;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Input;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Inspection;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Lookup;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Metadata;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Modification;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Movement;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Mutation;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Note;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Page;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Precision;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Property;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Region;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.RegionAction;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Search;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.SetCells;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.SheetAction;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.SheetChange;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Shift;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Statistics;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.TableAction;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.TableChange;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Validate;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.View;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.WorkbookEditRequest;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.WorkbookEditResult;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.WorkbookReadRequest;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.WorkbookReading;

final class SingleCallWorkbook {
    private static final String METADATA_SEPARATOR = "/";

    private SingleCallWorkbook() {}

    static WorkbookReading read(WorkbookReadRequest request) throws IOException {
        if (request.source().format().word()) return new WorkbookReading.Refused(new Refusal(Reason.FORMAT));
        try (OfficeDocumentEditing file = OfficeDocumentEditing.open(request.source())) {
            var context = new Context(OfficeDocumentEditing.initial(), 0, new OfficeSemanticChanges(Map.of()));
            var query = request.query();
            var cancelled = request.source().limits().cancelled();
            var sheets = WorkbookInspecting.sheetNames(file, request.memoryThreshold(), cancelled);
            var report = WorkbookInspecting.report(
                    file, new Inspection(request.source(), request.memoryThreshold(), context, lookup(query)));
            var cells = report.cells().stream().map(detail -> detail.cell()).toList();
            var groups = new LinkedHashMap<String, Statistics>();
            for (var bucket : report.groups()) bucket.key().ifPresent(key -> groups.put(key, bucket.statistics()));
            var metadata = new LinkedHashMap<String, String>();
            if (file.info().expandedBytes() <= request.memoryThreshold()) {
                var described = WorkbookInspecting.report(
                        file,
                        new Inspection(
                                request.source(),
                                request.memoryThreshold(),
                                context,
                                new Lookup(
                                        View.METADATA,
                                        Optional.empty(),
                                        Optional.empty(),
                                        Content.VALUES,
                                        new Page(0, 0),
                                        Optional.empty(),
                                        Optional.empty(),
                                        Optional.empty())));
                for (Property property : described.metadata()) {
                    metadata.put(property.group() + METADATA_SEPARATOR + property.name(), property.value());
                }
            }
            return new WorkbookReading.Read(file.revision(), sheets, cells, groups, metadata, report.baseline());
        } catch (Rejected failure) {
            return new WorkbookReading.Refused(failure.refusal());
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            return new WorkbookReading.Refused(new Refusal(Reason.FORMAT));
        }
    }

    private static Lookup lookup(SpreadsheetDocuments.Query query) {
        Optional<String> sheet = query.range().map(SpreadsheetDocuments.Range::sheet);
        Optional<String> area = query.range().map(SpreadsheetDocuments.Range::area);
        Page page = new Page(query.offset(), query.pageSize());
        if (query.group().isPresent()) {
            var group = query.group().get();
            return new Lookup(
                    View.AGGREGATE,
                    sheet,
                    area,
                    Content.VALUES,
                    page,
                    Optional.empty(),
                    Optional.of(new Aggregate(group.valueColumn(), OptionalInt.of(group.keyColumn()))),
                    Optional.empty());
        }
        if (!query.search().isEmpty()) {
            return new Lookup(
                    View.SEARCH,
                    sheet,
                    area,
                    Content.VALUES,
                    page,
                    Optional.of(new Search(query.search(), Set.of())),
                    Optional.empty(),
                    Optional.empty());
        }
        if (query.range().isPresent()) {
            return new Lookup(
                    View.RANGE,
                    sheet,
                    area,
                    Content.VALUES,
                    page,
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty());
        }
        return new Lookup(
                View.WORKBOOK,
                Optional.empty(),
                Optional.empty(),
                Content.VALUES,
                new Page(0, 0),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
    }

    static WorkbookEditResult edit(WorkbookEditRequest request, OutputStream output) throws IOException {
        if (request.source().format().word())
            return new WorkbookEditResult.Refused(new Refusal(Reason.FORMAT), Optional.empty());
        try (OfficeDocumentEditing file = OfficeDocumentEditing.open(request.source())) {
            file.requireEditable(request.source().format());
            var mutation = request.mutation();
            var context = new Context(OfficeDocumentEditing.initial(), 0, request.baseline());
            var report = WorkbookInspecting.report(
                    file,
                    new Inspection(
                            request.source(),
                            Long.MAX_VALUE,
                            context,
                            new Lookup(
                                    View.CELL,
                                    Optional.of(mutation.range().sheet()),
                                    Optional.of(first(mutation.range().area())),
                                    Content.VALUES,
                                    new Page(0, 1),
                                    Optional.empty(),
                                    Optional.empty(),
                                    Optional.empty())));
            var current = report.cells().get(0).cell().anchor();
            if (!current.equals(request.anchor())) return new WorkbookEditResult.Conflict(current);
            var modification = new Modification(
                    request.source(),
                    Long.MAX_VALUE,
                    Integer.MAX_VALUE,
                    context,
                    new Guard(0, List.of(report.cells().getFirst().position())),
                    command(mutation));
            return switch (WorkbookModifying.run(file, modification, output)) {
                case SpreadsheetDocuments.Changed changed ->
                    new WorkbookEditResult.Written(changed.edit().saved());
                case SpreadsheetDocuments.Trial trial ->
                    new WorkbookEditResult.Trial(
                            trial.cells().isEmpty()
                                    ? CellValues.EMPTY
                                    : trial.cells().get(0).cell().value());
                case SpreadsheetDocuments.Stale stale -> new WorkbookEditResult.Conflict(current);
                case SpreadsheetDocuments.Unchanged unchanged ->
                    new WorkbookEditResult.Refused(unchanged.reason(), unchanged.cell());
            };
        } catch (WorkbookCellFailure failure) {
            return new WorkbookEditResult.Refused(failure.refusal(), Optional.of(failure.cell()));
        } catch (Rejected failure) {
            return new WorkbookEditResult.Refused(failure.refusal(), Optional.empty());
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            return new WorkbookEditResult.Refused(new Refusal(Reason.FORMAT), Optional.empty());
        }
    }

    private static String first(String area) {
        int colon = area.indexOf(':');
        return colon < 0 ? area : area.substring(0, colon);
    }

    private static String text(Mutation mutation) throws Rejected {
        if (mutation.value() instanceof Input.Text text) return text.text();
        throw new Rejected(Reason.UNMAPPED_VALUE);
    }

    private static Command command(Mutation mutation) throws Rejected {
        var address = new Address(mutation.range().sheet(), mutation.range().area());
        var cell = new Address(mutation.range().sheet(), first(mutation.range().area()));
        var position = org.apache.poi.ss.util.CellRangeAddress.valueOf(
                first(mutation.range().area()));
        return switch (mutation.action()) {
            case SET ->
                new SetCells(
                        address,
                        List.of(new Entry(first(mutation.range().area()), mutation.value())),
                        Precision.EXACT_TEXT);
            case CLEAR -> new Region(RegionAction.CLEAR, address);
            case RECALCULATE -> new Calculate(cell, true);
            case TRIAL -> new Calculate(cell, false);
            case STYLE -> {
                var style = mutation.style().orElseThrow(() -> new Rejected(Reason.STYLE));
                Optional<String> color = style.color() == 0
                        ? Optional.empty()
                        : Optional.ofNullable(HSSFColor.getIndexHash().get((int) style.color()))
                                .map(indexed -> {
                                    short[] rgb = indexed.getTriplet();
                                    return String.format("%02X%02X%02X", rgb[0], rgb[1], rgb[2]);
                                });
                yield new FormatCells(
                        address,
                        new Decoration(
                                Optional.of(style.numberFormat()),
                                Optional.of(style.bold()),
                                Optional.of(style.italic()),
                                color,
                                Optional.empty(),
                                Optional.empty(),
                                Optional.empty(),
                                Optional.empty()));
            }
            case MERGE -> new Region(RegionAction.MERGE, address);
            case SPLIT -> new Region(RegionAction.SPLIT, address);
            case INSERT_ROW ->
                new Shift(mutation.range().sheet(), Axis.ROW, Movement.INSERT, position.getFirstRow(), 1, List.of());
            case DELETE_ROW ->
                new Shift(mutation.range().sheet(), Axis.ROW, Movement.DELETE, position.getFirstRow(), 1, List.of());
            case INSERT_COLUMN ->
                new Shift(
                        mutation.range().sheet(),
                        Axis.COLUMN,
                        Movement.INSERT,
                        position.getFirstColumn(),
                        1,
                        List.of());
            case DELETE_COLUMN ->
                new Shift(
                        mutation.range().sheet(),
                        Axis.COLUMN,
                        Movement.DELETE,
                        position.getFirstColumn(),
                        1,
                        List.of());
            case ADD_SHEET ->
                new SheetChange(SheetAction.ADD, Optional.empty(), Optional.of(text(mutation)), OptionalInt.empty());
            case DELETE_SHEET ->
                new SheetChange(
                        SheetAction.DELETE,
                        Optional.of(mutation.range().sheet()),
                        Optional.empty(),
                        OptionalInt.empty());
            case RENAME_SHEET ->
                new SheetChange(
                        SheetAction.RENAME,
                        Optional.of(mutation.range().sheet()),
                        Optional.of(text(mutation)),
                        OptionalInt.empty());
            case ORDER_SHEET ->
                new SheetChange(
                        SheetAction.ORDER,
                        Optional.of(mutation.range().sheet()),
                        Optional.empty(),
                        OptionalInt.of(index(text(mutation))));
            case HIDE_SHEET ->
                new SheetChange(
                        SheetAction.HIDE, Optional.of(mutation.range().sheet()), Optional.empty(), OptionalInt.empty());
            case DEFINE_NAME -> new DefineName(mutation.name(), Optional.empty(), text(mutation));
            case CREATE_TABLE ->
                new TableChange(
                        TableAction.CREATE,
                        mutation.range().sheet(),
                        text(mutation),
                        Optional.of(mutation.range().area()),
                        Optional.empty());
            case RESIZE_TABLE ->
                new TableChange(
                        TableAction.RESIZE,
                        mutation.range().sheet(),
                        mutation.name(),
                        Optional.of(mutation.range().area()),
                        Optional.empty());
            case RENAME_TABLE ->
                new TableChange(
                        TableAction.RENAME,
                        mutation.range().sheet(),
                        mutation.name(),
                        Optional.empty(),
                        Optional.of(text(mutation)));
            case VALIDATE ->
                new Validate(address, Constraint.CUSTOM, Optional.empty(), text(mutation), Optional.empty(), true);
            case COMMENT -> new Note(cell, Optional.of(text(mutation)), Optional.empty());
            case REMOVE_COMMENT -> new Note(cell, Optional.empty(), Optional.empty());
            case METADATA ->
                new Metadata(List.of(new Property(WorkbookMetadata.CORE, mutation.name(), text(mutation))));
        };
    }

    private static int index(String text) throws Rejected {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException malformed) {
            throw new Rejected(Reason.UNMAPPED_VALUE);
        }
    }
}
