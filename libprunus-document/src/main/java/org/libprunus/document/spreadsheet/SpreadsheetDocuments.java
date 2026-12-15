package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.libprunus.document.OfficeDocumentEditing.*;
import org.libprunus.document.OfficeSemanticChanges;

public final class SpreadsheetDocuments {
    private SpreadsheetDocuments() {}

    public enum Origin {
        VALUE("value"),
        CACHED("cached"),
        NO_CACHE("no_cache"),
        CALCULATED("calculated");

        public final String wire;

        Origin(String wire) {
            this.wire = wire;
        }
    }

    public enum Kind {
        EMPTY("empty"),
        STRING("string"),
        NUMBER("number"),
        BOOLEAN("boolean"),
        ERROR("error"),
        DATE("date"),
        INVALID_DATE("invalid_date");

        public final String wire;

        Kind(String wire) {
            this.wire = wire;
        }
    }

    public record Value(Kind kind, String raw, String display) {}

    public record Cell(Anchor anchor, Value value, Origin origin, Optional<String> formula, Optional<String> comment) {}

    public record Range(String sheet, String area) {}

    public record Group(int keyColumn, int valueColumn) {}

    public record Statistics(
            long count,
            BigDecimal sum,
            Optional<BigDecimal> minimum,
            Optional<BigDecimal> maximum,
            Optional<BigDecimal> average) {}

    public record Query(Optional<Range> range, String search, int offset, int pageSize, Optional<Group> group) {}

    public record WorkbookReadRequest(Source source, long memoryThreshold, Query query) {}

    public sealed interface WorkbookReading {
        record Read(
                Revision revision,
                List<String> sheets,
                List<Cell> cells,
                Map<String, Statistics> groups,
                Map<String, String> metadata,
                OfficeSemanticChanges baseline)
                implements WorkbookReading {}

        record Refused(Refusal reason) implements WorkbookReading {}
    }

    public enum Action {
        SET,
        CLEAR,
        RECALCULATE,
        TRIAL,
        STYLE,
        MERGE,
        SPLIT,
        INSERT_ROW,
        DELETE_ROW,
        INSERT_COLUMN,
        DELETE_COLUMN,
        ADD_SHEET,
        DELETE_SHEET,
        RENAME_SHEET,
        ORDER_SHEET,
        HIDE_SHEET,
        DEFINE_NAME,
        CREATE_TABLE,
        RESIZE_TABLE,
        RENAME_TABLE,
        VALIDATE,
        COMMENT,
        REMOVE_COMMENT,
        METADATA
    }

    public sealed interface Input {
        record Text(String text) implements Input {}

        record Number(BigDecimal number) implements Input {}

        record Flag(boolean value) implements Input {}

        record Empty() implements Input {}

        record Formula(String expression) implements Input {
            public Formula {
                if (expression.startsWith("=")) expression = expression.substring(1);
            }
        }
    }

    public record Style(String numberFormat, boolean bold, boolean italic, short color) {}

    public record Mutation(Action action, Range range, Input value, String name, Optional<Style> style) {}

    public record WorkbookEditRequest(
            Source source, Anchor anchor, Mutation mutation, OfficeSemanticChanges baseline) {}

    public sealed interface WorkbookEditResult {
        record Written(Saved saved) implements WorkbookEditResult {}

        record Trial(Value calculated) implements WorkbookEditResult {}

        record Conflict(Anchor current) implements WorkbookEditResult {}

        record Refused(Refusal reason, Optional<RefusedCell> cell) implements WorkbookEditResult {}
    }

    public static WorkbookReading read(WorkbookReadRequest request) throws IOException {
        return SingleCallWorkbook.read(request);
    }

    public static WorkbookEditResult edit(WorkbookEditRequest request, OutputStream output) throws IOException {
        return SingleCallWorkbook.edit(request, output);
    }

    public enum Precision {
        EXACT_TEXT,
        REFUSE,
        ROUND
    }

    public enum Output {
        XLSX,
        CSV
    }

    public record Column(List<String> path, int order) {
        public Column {
            path = List.copyOf(path);
        }
    }

    public record TableFormat(Output output, Precision precision, char separator) {}

    public record TabularRenderRequest(List<Column> columns, List<Map<List<String>, Input>> rows, TableFormat format) {
        public TabularRenderRequest {
            columns = List.copyOf(columns);
            rows = rows.stream().map(Map::copyOf).toList();
        }
    }

    public sealed interface TabularRenderResult {
        record Written(int rows) implements TabularRenderResult {}

        record Refused(Reason reason, int row, Column column) implements TabularRenderResult {}
    }

    public static TabularRenderResult render(TabularRenderRequest request, OutputStream output) throws IOException {
        return render(request, Integer.MAX_VALUE, output);
    }

    public static TabularRenderResult render(
            TabularRenderRequest request, int maximumExpansionCharacters, OutputStream output) throws IOException {
        return TableOutput.write(request, maximumExpansionCharacters, output);
    }

    public enum View {
        WORKBOOK,
        SHEET,
        RANGE,
        CELL,
        SEARCH,
        AGGREGATE,
        METADATA,
        XML,
        DIFF
    }

    public enum Content {
        VALUES,
        DISPLAY,
        FORMULAS
    }

    public enum SearchIn {
        VALUE,
        DISPLAY,
        FORMULA,
        COMMENT
    }

    public enum Part {
        WORKBOOK,
        STYLES,
        SHARED_STRINGS,
        THEME,
        SHEET
    }

    public enum DateOutput {
        ISO,
        SERIAL
    }

    public record Page(int offset, int count) {}

    public record Search(String text, Set<SearchIn> fields) {
        public Search {
            fields = Set.copyOf(fields);
        }
    }

    public record Aggregate(int valueColumn, OptionalInt keyColumn) {}

    public record Lookup(
            View view,
            Optional<String> sheet,
            Optional<String> area,
            Content content,
            Page page,
            Optional<Search> search,
            Optional<Aggregate> aggregate,
            Optional<Part> part) {}

    public record Inspection(Source source, long memoryThreshold, Context context, Lookup lookup) {}

    public record Marker(String address, String name, int start, int endExclusive) {}

    public record Property(String group, String name, String value) {}

    public record Profile(String handle, String name, List<Property> properties) {
        public Profile {
            properties = List.copyOf(properties);
        }
    }

    public record Detail(
            Position position,
            String sheet,
            String address,
            Cell cell,
            List<Property> properties,
            List<Marker> markers) {
        public Detail {
            properties = List.copyOf(properties);
            markers = List.copyOf(markers);
        }
    }

    public record Bucket(Optional<String> key, Statistics statistics, long skipped) {}

    public record Report(
            Info info,
            Index index,
            OfficeSemanticChanges baseline,
            List<Profile> profiles,
            List<Detail> cells,
            List<Bucket> groups,
            List<Property> metadata,
            Optional<String> xml,
            Optional<Integer> next,
            List<OfficeSemanticChanges.Change> changes,
            Optional<Position> rangeAnchor) {
        public Report {
            profiles = List.copyOf(profiles);
            cells = List.copyOf(cells);
            groups = List.copyOf(groups);
            metadata = List.copyOf(metadata);
            changes = List.copyOf(changes);
        }
    }

    public sealed interface Reading {}

    public record Found(Report report) implements Reading {}

    public record Unreadable(Refusal reason) implements Reading {}

    public record Address(String sheet, String area) {}

    public record Entry(String coordinate, Input value) {}

    public record Date(String iso) implements Input {}

    public sealed interface Command {}

    public record FillFormula(Address range, Input.Formula formula) implements Command {}

    public record SetCells(Address range, List<Entry> cells, Precision precision) implements Command {
        public SetCells {
            cells = List.copyOf(cells);
        }
    }

    public enum RegionAction {
        CLEAR,
        MERGE,
        SPLIT
    }

    public record Region(RegionAction action, Address range) implements Command {}

    public record Calculate(Address range, boolean writeBack) implements Command {}

    public record Decoration(
            Optional<String> format,
            Optional<Boolean> bold,
            Optional<Boolean> italic,
            Optional<String> fontColor,
            Optional<String> fillColor,
            Optional<String> alignment,
            Optional<Boolean> wrap,
            Optional<String> border) {}

    public record FormatCells(Address range, Decoration patch) implements Command {}

    public enum Axis {
        ROW,
        COLUMN
    }

    public enum Movement {
        INSERT,
        DELETE
    }

    public record ColumnInput(int column, Input value) {}

    public record RowInput(List<ColumnInput> cells) {
        public RowInput {
            cells = List.copyOf(cells);
        }
    }

    public record Shift(String sheet, Axis axis, Movement movement, int at, int count, List<RowInput> rows)
            implements Command {
        public Shift {
            rows = List.copyOf(rows);
        }
    }

    public enum SheetAction {
        ADD,
        DELETE,
        RENAME,
        ORDER,
        HIDE
    }

    public record SheetChange(SheetAction action, Optional<String> sheet, Optional<String> name, OptionalInt index)
            implements Command {}

    public record DefineName(String name, Optional<String> scope, String formula) implements Command {}

    public enum TableAction {
        CREATE,
        RESIZE,
        RENAME
    }

    public record TableChange(
            TableAction action, String sheet, String name, Optional<String> area, Optional<String> newName)
            implements Command {}

    public enum Constraint {
        LIST,
        WHOLE,
        DECIMAL,
        DATE,
        TEXT_LENGTH,
        CUSTOM
    }

    public enum Operator {
        BETWEEN,
        NOT_BETWEEN,
        EQUAL,
        NOT_EQUAL,
        GREATER,
        LESS,
        AT_LEAST,
        AT_MOST
    }

    public record Validate(
            Address range,
            Constraint type,
            Optional<Operator> operator,
            String first,
            Optional<String> second,
            boolean allowBlank)
            implements Command {}

    public record Note(Address cell, Optional<String> text, Optional<String> author) implements Command {}

    public record Metadata(List<Property> properties) implements Command {
        public Metadata {
            properties = List.copyOf(properties);
        }
    }

    public record Modification(
            Source source,
            long memoryThreshold,
            int maximumExpansionCharacters,
            Context context,
            Guard guard,
            Command command) {}

    public sealed interface Modified {}

    public record Changed(Edit edit, List<OfficeSemanticChanges.Change> callChanges) implements Modified {
        public Changed {
            callChanges = List.copyOf(callChanges);
        }
    }

    public record Trial(List<Detail> cells) implements Modified {
        public Trial {
            cells = List.copyOf(cells);
        }
    }

    public sealed interface RefusedValue {
        record Submitted(Input value) implements RefusedValue {
            @Override
            public String toString() {
                return "Submitted";
            }
        }

        record Observed(Value value, Origin origin, Optional<String> formula) implements RefusedValue {
            @Override
            public String toString() {
                return "Observed";
            }
        }
    }

    public record RefusedCell(String sheet, String address, RefusedValue value) {
        @Override
        public String toString() {
            return "RefusedCell";
        }
    }

    public record Stale(Conflict conflict, Optional<RefusedCell> cell, Optional<Report> range) implements Modified {}

    public record Unchanged(Refusal reason, Optional<RefusedCell> cell) implements Modified {}

    public record Csv(
            Source source,
            long memoryThreshold,
            Address range,
            Content content,
            DateOutput dates,
            char separator,
            int maximumExpansionCharacters) {}

    public record CsvReport(long rows, int columns, long guardedCells) {}

    public sealed interface Exported {}

    public record Produced(CsvReport report) implements Exported {}

    public record NotProduced(Refusal reason) implements Exported {}

    public static Reading inspectContent(Inspection request) throws IOException {
        return WorkbookInspecting.inspect(request);
    }

    public static Modified modify(Modification request, OutputStream output) throws IOException {
        return WorkbookModifying.modify(request, output);
    }

    public static Exported export(Csv request, OutputStream output) throws IOException {
        return WorkbookCsv.export(request, output);
    }
}
