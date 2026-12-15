package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.apache.poi.hssf.eventusermodel.EventWorkbookBuilder.SheetRecordCollectingListener;
import org.apache.poi.hssf.eventusermodel.FormatTrackingHSSFListener;
import org.apache.poi.hssf.eventusermodel.HSSFEventFactory;
import org.apache.poi.hssf.eventusermodel.HSSFListener;
import org.apache.poi.hssf.eventusermodel.HSSFRequest;
import org.apache.poi.hssf.model.HSSFFormulaParser;
import org.apache.poi.hssf.record.ArrayRecord;
import org.apache.poi.hssf.record.BOFRecord;
import org.apache.poi.hssf.record.BlankRecord;
import org.apache.poi.hssf.record.BoolErrRecord;
import org.apache.poi.hssf.record.BoundSheetRecord;
import org.apache.poi.hssf.record.CellValueRecordInterface;
import org.apache.poi.hssf.record.ColumnInfoRecord;
import org.apache.poi.hssf.record.CommonObjectDataSubRecord;
import org.apache.poi.hssf.record.DateWindow1904Record;
import org.apache.poi.hssf.record.EOFRecord;
import org.apache.poi.hssf.record.FormulaRecord;
import org.apache.poi.hssf.record.LabelRecord;
import org.apache.poi.hssf.record.LabelSSTRecord;
import org.apache.poi.hssf.record.MergeCellsRecord;
import org.apache.poi.hssf.record.MulRKRecord;
import org.apache.poi.hssf.record.NoteRecord;
import org.apache.poi.hssf.record.NumberRecord;
import org.apache.poi.hssf.record.ObjRecord;
import org.apache.poi.hssf.record.ProtectRecord;
import org.apache.poi.hssf.record.RKRecord;
import org.apache.poi.hssf.record.Record;
import org.apache.poi.hssf.record.RowRecord;
import org.apache.poi.hssf.record.SharedFormulaRecord;
import org.apache.poi.hssf.record.StringRecord;
import org.apache.poi.hssf.record.TextObjectRecord;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.ss.formula.ptg.ExpPtg;
import org.apache.poi.ss.formula.ptg.Ptg;
import org.apache.poi.ss.util.CellAddress;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.EventNotes.Note;
import org.libprunus.document.spreadsheet.EventNotes.Notes;
import org.libprunus.document.spreadsheet.EventNotes.Stopped;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Kind;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Origin;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Value;
import org.libprunus.document.spreadsheet.WorkbookScan.CellFacts;
import org.libprunus.document.spreadsheet.WorkbookScan.SheetInfo;
import org.libprunus.document.spreadsheet.WorkbookScan.Visitor;

final class BinaryEvents {
    private BinaryEvents() {}

    static void read(Path path, BooleanSupplier cancelled, CellValues values, Visitor visitor) throws IOException {
        try (var system = new POIFSFileSystem(path.toFile(), true)) {
            var notes = new BinaryNotes(cancelled);
            var prepass = new HSSFRequest();
            prepass.addListenerForAllRecords(notes);
            new HSSFEventFactory().processWorkbookEvents(prepass, system);
            try (var listener = new Binary(values, visitor, notes.bySheet(), cancelled)) {
                var request = new HSSFRequest();
                request.addListenerForAllRecords(listener.collector);
                new HSSFEventFactory().processWorkbookEvents(request, system);
                listener.finish();
            }
        } catch (Stopped stopped) {
            throw stopped.reason;
        }
    }

    // BIFF comments follow their cells, so collect them before emitting cells with notes.
    private static final class BinaryNotes implements HSSFListener {
        private final BooleanSupplier cancelled;
        private final Map<Integer, Map<CellAddress, Note>> bySheet = new HashMap<>();
        private final Map<Integer, String> texts = new HashMap<>();
        private int sheet = -1;
        private int lastObject = -1;
        private int depth;

        BinaryNotes(BooleanSupplier cancelled) {
            this.cancelled = cancelled;
        }

        Map<Integer, Map<CellAddress, Note>> bySheet() {
            return bySheet;
        }

        @Override
        public void processRecord(Record record) {
            if (cancelled.getAsBoolean()) throw new Stopped(new Rejected(Reason.CANCELLED));
            switch (record) {
                case BOFRecord start -> {
                    if (start.getType() == BOFRecord.TYPE_WORKSHEET && depth == 0) {
                        sheet++;
                        texts.clear();
                        lastObject = -1;
                    }
                    depth++;
                }
                case EOFRecord ignored -> depth--;
                case ObjRecord object -> {
                    lastObject = -1;
                    for (var part : object.getSubRecords()) {
                        if (part instanceof CommonObjectDataSubRecord common
                                && common.getObjectType() == CommonObjectDataSubRecord.OBJECT_TYPE_COMMENT) {
                            lastObject = common.getObjectId();
                        }
                    }
                }
                case TextObjectRecord text -> {
                    if (lastObject >= 0) texts.put(lastObject, text.getStr().getString());
                    lastObject = -1;
                }
                case NoteRecord note ->
                    bySheet.computeIfAbsent(sheet, ignored -> new HashMap<>())
                            .put(
                                    new CellAddress(note.getRow(), note.getColumn()),
                                    new Note(texts.getOrDefault(note.getShapeId(), ""), note.getAuthor()));
                default -> {}
            }
        }
    }

    private static final class Waiting {
        private final FormulaRecord record;
        private final CellAddress address;
        private Optional<String> formula = Optional.empty();
        private Optional<String> text = Optional.empty();

        Waiting(FormulaRecord record, CellAddress address) {
            this.record = record;
            this.address = address;
        }
    }

    private static final class Binary implements HSSFListener, AutoCloseable {
        private final CellValues values;
        private final Visitor visitor;
        private final Map<Integer, Map<CellAddress, Note>> notes;
        private final BooleanSupplier cancelled;
        private final FormatTrackingHSSFListener formats = new FormatTrackingHSSFListener(this);
        private final SheetRecordCollectingListener collector = new SheetRecordCollectingListener(formats);
        private final Map<Long, SharedFormulaRecord> sharedRecords = new HashMap<>();
        private final Map<Long, ArrayRecord> arrayRecords = new HashMap<>();
        private @Nullable HSSFWorkbook workbook;
        private @Nullable Waiting waiting;
        private SheetInfo info = new SheetInfo(-1, "");
        private Notes order;
        private int sheet = -1;
        private boolean started;
        private boolean emitting;
        private int hiddenStart = -1;
        private int hiddenEnd = -2;
        private int depth;

        Binary(
                CellValues values,
                Visitor visitor,
                Map<Integer, Map<CellAddress, Note>> notes,
                BooleanSupplier cancelled) {
            this.values = values;
            this.visitor = visitor;
            this.notes = notes;
            this.cancelled = cancelled;
            this.order = new Notes(Map.of(), visitor);
        }

        void finish() {
            flush();
        }

        private static long key(int row, int column) {
            return ((long) row << 16) | column;
        }

        @Override
        public void processRecord(Record record) {
            if (cancelled.getAsBoolean()) throw new Stopped(new Rejected(Reason.CANCELLED));
            if (!(record instanceof StringRecord
                    || record instanceof SharedFormulaRecord
                    || record instanceof ArrayRecord)) {
                flush();
            }
            if (record instanceof DateWindow1904Record date) values.date1904(date.getWindowing() != 0);
            if (record instanceof BOFRecord start) {
                if (start.getType() == BOFRecord.TYPE_WORKSHEET && depth == 0) beginSheet();
                depth++;
                return;
            }
            if (record instanceof EOFRecord) {
                depth--;
                if (depth == 0) endSheet();
                return;
            }
            if (!emitting) return;
            switch (record) {
                case ProtectRecord protect -> info.protectedSheet = protect.getProtect();
                case MergeCellsRecord merges -> {
                    for (int index = 0; index < merges.getNumAreas(); index++) {
                        info.merges.add(merges.getAreaAt(index).formatAsString());
                    }
                }
                case ColumnInfoRecord columns -> {
                    if (columns.getHidden()) {
                        info.hiddenColumns.add(WorkbookScan.range(columns.getFirstColumn(), columns.getLastColumn()));
                    }
                }
                case RowRecord rowRecord -> hidden(rowRecord);
                case SharedFormulaRecord range -> {
                    sharedRecords.put(key(range.getFirstRow(), range.getFirstColumn()), range);
                    Waiting current = waiting;
                    if (current != null) current.formula = Optional.of(render(range.getFormulaTokens(current.record)));
                }
                case ArrayRecord array -> {
                    arrayRecords.put(key(array.getFirstRow(), array.getFirstColumn()), array);
                    Waiting current = waiting;
                    if (current != null) current.formula = Optional.of(render(array.getFormulaTokens()));
                }
                case StringRecord text -> {
                    Waiting current = waiting;
                    if (current != null) current.text = Optional.of(text.getString());
                }
                default -> cells(record);
            }
        }

        private void hidden(RowRecord record) {
            if (!record.getZeroHeight()) return;
            int number = record.getRowNumber();
            if (hiddenStart >= 0 && number == hiddenEnd + 1) {
                hiddenEnd = number;
                return;
            }
            if (hiddenStart >= 0) info.hiddenRows.add(WorkbookScan.range(hiddenStart, hiddenEnd));
            hiddenStart = number;
            hiddenEnd = number;
        }

        private void beginSheet() {
            sheet++;
            var names = BoundSheetRecord.orderByBofPosition(Arrays.asList(collector.getBoundSheetRecords()));
            var bound = names[sheet];
            emitting = visitor.wants(sheet, bound.getSheetname());
            hiddenStart = -1;
            hiddenEnd = -2;
            sharedRecords.clear();
            arrayRecords.clear();
            if (!emitting) return;
            if (!started) {
                started = true;
                visitor.book(values.date1904());
            }
            info = new SheetInfo(sheet, bound.getSheetname());
            info.visibility = bound.isVeryHidden() ? "VERY_HIDDEN" : bound.isHidden() ? "HIDDEN" : "VISIBLE";
            visitor.sheet(info);
            order = new Notes(notes.getOrDefault(sheet, Map.of()), visitor);
        }

        private void endSheet() {
            if (!emitting) return;
            if (hiddenStart >= 0) info.hiddenRows.add(WorkbookScan.range(hiddenStart, hiddenEnd));
            order.finish();
            visitor.sheetEnd(info);
            emitting = false;
        }

        private String render(Ptg[] tokens) {
            HSSFWorkbook stub = workbook;
            if (stub == null) {
                stub = collector.getStubHSSFWorkbook();
                workbook = stub;
            }
            return HSSFFormulaParser.toFormulaString(stub, tokens);
        }

        private void flush() {
            Waiting done = waiting;
            if (done == null) return;
            waiting = null;
            var record = done.record;
            Optional<String> formula = done.formula;
            if (formula.isEmpty()) {
                Ptg[] tokens = record.getParsedExpression();
                if (tokens.length == 1 && tokens[0] instanceof ExpPtg link) {
                    long master = key(link.getRow(), link.getColumn());
                    SharedFormulaRecord range = sharedRecords.get(master);
                    ArrayRecord array = arrayRecords.get(master);
                    if (range != null) {
                        formula = Optional.of(render(range.getFormulaTokens(record)));
                    } else if (array != null) {
                        formula = Optional.of(render(array.getFormulaTokens()));
                    } else {
                        formula = Optional.of("");
                    }
                } else {
                    formula = Optional.of(render(tokens));
                }
            }
            Value value = switch (record.getCachedResultType()) {
                case ERROR -> CellValues.error(record.getCachedErrorValue());
                case BOOLEAN -> CellValues.literal(Kind.BOOLEAN, Boolean.toString(record.getCachedBooleanValue()));
                case NUMERIC -> number(record, record.getValue());
                case STRING -> CellValues.literal(Kind.STRING, done.text.orElse(""));
                case _NONE, FORMULA, BLANK -> CellValues.EMPTY;
            };
            emit(done.address, value, Origin.CACHED, formula, formats.getFormatString(record));
        }

        private Value number(CellValueRecordInterface cell, double value) {
            return values.number(value, formats.getFormatIndex(cell), formats.getFormatString(cell));
        }

        private void emit(
                CellAddress address, Value value, Origin origin, Optional<String> formula, @Nullable String format) {
            String pattern = format == null ? WorkbookScan.BLANK_PATTERN : format;
            Optional<Note> note = order.take(address);
            visitor.cell(new CellFacts(
                    address,
                    value,
                    origin,
                    formula,
                    note.map(Note::text),
                    note.map(Note::author),
                    pattern,
                    () -> "xf:" + pattern,
                    List::of));
        }

        private void cells(Record record) {
            if (record instanceof MulRKRecord numbers) {
                for (int index = 0; index < numbers.getNumColumns(); index++) {
                    int column = numbers.getFirstColumn() + index;
                    var address = new CellAddress(numbers.getRow(), column);
                    var member = new XfProbe(numbers.getRow(), column, numbers.getXFAt(index));
                    emit(
                            address,
                            number(member, numbers.getRKNumberAt(index)),
                            Origin.VALUE,
                            Optional.empty(),
                            formats.getFormatString(member));
                }
                return;
            }
            if (!(record instanceof CellValueRecordInterface item)) return;
            var address = new CellAddress(item.getRow(), item.getColumn());
            if (record instanceof FormulaRecord expression) {
                waiting = new Waiting(expression, address);
                return;
            }
            Optional<Value> value = Optional.ofNullable(
                    switch (record) {
                        case LabelSSTRecord label ->
                            CellValues.literal(
                                    Kind.STRING,
                                    collector
                                            .getSSTRecord()
                                            .getString(label.getSSTIndex())
                                            .toString());
                        case LabelRecord label -> CellValues.literal(Kind.STRING, label.getValue());
                        case BoolErrRecord flag ->
                            flag.isBoolean()
                                    ? CellValues.literal(Kind.BOOLEAN, Boolean.toString(flag.getBooleanValue()))
                                    : CellValues.error(flag.getErrorValue());
                        case NumberRecord number -> number(item, number.getValue());
                        case RKRecord number -> number(item, number.getRKNumber());
                        case BlankRecord ignored -> CellValues.EMPTY;
                        default -> null;
                    });
            if (value.isEmpty()) return;
            emit(address, value.get(), Origin.VALUE, Optional.empty(), formats.getFormatString(item));
        }

        @Override
        public void close() throws IOException {
            HSSFWorkbook stub = workbook;
            if (stub != null) stub.close();
        }
    }

    // Lets the format tracker read the style of one member of a packed number record.
    private record XfProbe(int row, int column, short xf) implements CellValueRecordInterface {
        @Override
        public int getRow() {
            return row;
        }

        @Override
        public short getColumn() {
            return (short) column;
        }

        @Override
        public void setRow(int value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void setColumn(short value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void setXFIndex(short value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public short getXFIndex() {
            return xf;
        }
    }
}
