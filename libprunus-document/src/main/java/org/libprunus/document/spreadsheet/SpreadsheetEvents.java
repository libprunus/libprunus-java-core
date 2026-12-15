package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.formula.FormulaParseException;
import org.apache.poi.ss.formula.FormulaParser;
import org.apache.poi.ss.formula.FormulaRenderer;
import org.apache.poi.ss.formula.FormulaType;
import org.apache.poi.ss.formula.SharedFormula;
import org.apache.poi.ss.formula.ptg.Ptg;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.Comments;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFEvaluationWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Format;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.EventNotes.Note;
import org.libprunus.document.spreadsheet.EventNotes.Notes;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Kind;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Origin;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Property;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Value;
import org.libprunus.document.spreadsheet.WorkbookScan.CellFacts;
import org.libprunus.document.spreadsheet.WorkbookScan.SheetInfo;
import org.libprunus.document.spreadsheet.WorkbookScan.Visitor;

final class SpreadsheetEvents {
    private SpreadsheetEvents() {}

    static void read(OfficeDocumentEditing file, BooleanSupplier cancelled, CellValues values, Visitor visitor)
            throws IOException {
        if (file.revision().format() == Format.XLS) {
            BinaryEvents.read(file.path(), cancelled, values, visitor);
            return;
        }
        try (var archive = OPCPackage.open(file.path().toFile(), PackageAccess.READ)) {
            var reader = new XSSFReader(archive);
            reader.setUseReadOnlySharedStringsTable(true);
            var factory = XMLInputFactory.newDefaultFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            var states = new ArrayList<String[]>();
            int active = 0;
            try (var workbook = reader.getWorkbookData()) {
                var xml = factory.createXMLStreamReader(workbook);
                try {
                    while (xml.hasNext()) {
                        if (xml.next() != XMLStreamConstants.START_ELEMENT) continue;
                        switch (xml.getLocalName()) {
                            case "workbookPr" -> {
                                String value = xml.getAttributeValue(null, "date1904");
                                values.date1904("1".equals(value) || Boolean.parseBoolean(value));
                            }
                            case "workbookView" -> {
                                String tab = xml.getAttributeValue(null, "activeTab");
                                if (tab != null) active = Integer.parseInt(tab);
                            }
                            case "sheet" ->
                                states.add(new String[] {
                                    xml.getAttributeValue(null, "name"), stateOf(xml.getAttributeValue(null, "state"))
                                });
                            default -> {}
                        }
                    }
                } finally {
                    xml.close();
                }
            }
            visitor.book(values.date1904());
            var styles = reader.getStylesTable();
            var strings = reader.getSharedStringsTable();
            try (var stub = new Shared(states)) {
                var sheets = reader.getSheetIterator();
                int ordinal = 0;
                while (sheets.hasNext()) {
                    try (var sheet = sheets.next()) {
                        String name = sheets.getSheetName();
                        int position = ordinal++;
                        if (!visitor.wants(position, name)) continue;
                        var info = new SheetInfo(position, name);
                        info.visibility = position < states.size() ? states.get(position)[1] : "VISIBLE";
                        info.active = position == active;
                        visitor.sheet(info);
                        new Xml(values, visitor, styles, strings, sheets.getSheetComments(), stub, cancelled)
                                .read(factory, sheet, info, position);
                        visitor.sheetEnd(info);
                    }
                }
            }
        } catch (OpenXML4JException | XMLStreamException invalid) {
            throw new Rejected(Reason.FORMAT);
        }
    }

    private static String stateOf(@Nullable String state) {
        if ("hidden".equals(state)) return "HIDDEN";
        return "veryHidden".equals(state) ? "VERY_HIDDEN" : "VISIBLE";
    }

    // A stand-in workbook that only knows the sheet names, enough to read a shared formula at another address.
    private static final class Shared implements AutoCloseable {
        private final List<String[]> sheets;
        private final Map<Integer, Master> masters = new HashMap<>();
        private @Nullable XSSFWorkbook stub;
        private @Nullable XSSFEvaluationWorkbook parsing;
        private boolean unavailable;

        Shared(List<String[]> sheets) {
            this.sheets = sheets;
        }

        record Master(String formula, int row, int column) {}

        void master(int index, String formula, CellAddress at) {
            masters.put(index, new Master(formula, at.getRow(), at.getColumn()));
        }

        Optional<String> follow(int index, CellAddress at, int sheet) {
            Master master = masters.get(index);
            if (master == null) return Optional.empty();
            XSSFEvaluationWorkbook evaluation = parsing;
            if (evaluation == null && !unavailable) {
                try {
                    var created = new XSSFWorkbook();
                    stub = created;
                    for (var entry : sheets) created.createSheet(entry[0]);
                    evaluation = XSSFEvaluationWorkbook.create(created);
                    parsing = evaluation;
                } catch (IllegalArgumentException invalid) {
                    unavailable = true;
                }
            }
            if (evaluation == null) return Optional.of(master.formula());
            try {
                Ptg[] tokens = FormulaParser.parse(master.formula(), evaluation, FormulaType.CELL, sheet, at.getRow());
                Ptg[] moved = new SharedFormula(SpreadsheetVersion.EXCEL2007)
                        .convertSharedFormulas(tokens, at.getRow() - master.row(), at.getColumn() - master.column());
                return Optional.of(FormulaRenderer.toFormulaString(evaluation, moved));
            } catch (FormulaParseException unresolvable) {
                return Optional.of(master.formula());
            }
        }

        @Override
        public void close() throws IOException {
            XSSFWorkbook created = stub;
            if (created != null) created.close();
        }
    }

    private static final class Xml {
        private final CellValues values;
        private final Visitor visitor;
        private final StylesTable styles;
        private final SharedStrings strings;
        private final @Nullable Comments comments;
        private final Shared shared;
        private final BooleanSupplier cancelled;
        private int row = -1;
        private int column = -1;

        Xml(
                CellValues values,
                Visitor visitor,
                StylesTable styles,
                SharedStrings strings,
                @Nullable Comments comments,
                Shared shared,
                BooleanSupplier cancelled) {
            this.values = values;
            this.visitor = visitor;
            this.styles = styles;
            this.strings = strings;
            this.comments = comments;
            this.shared = shared;
            this.cancelled = cancelled;
        }

        void read(XMLInputFactory factory, InputStream sheet, SheetInfo info, int position)
                throws XMLStreamException, Rejected {
            var notes = new HashMap<CellAddress, Note>();
            Comments table = comments;
            if (table != null) {
                for (var iterator = table.getCellAddresses(); iterator.hasNext(); ) {
                    CellAddress address = iterator.next();
                    var comment = table.findCellComment(address);
                    if (comment != null) {
                        notes.put(address, new Note(comment.getString().getString(), comment.getAuthor()));
                    }
                }
            }
            var order = new Notes(notes, visitor);
            var xml = factory.createXMLStreamReader(sheet);
            int hiddenStart = -1;
            int hiddenEnd = -2;
            try {
                while (xml.hasNext()) {
                    if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
                    if (xml.next() != XMLStreamConstants.START_ELEMENT) continue;
                    switch (xml.getLocalName()) {
                        case "row" -> {
                            String number = xml.getAttributeValue(null, "r");
                            row = number == null ? row + 1 : Integer.parseInt(number) - 1;
                            column = -1;
                            if (isTrue(xml.getAttributeValue(null, "hidden"))) {
                                if (hiddenStart >= 0 && row == hiddenEnd + 1) {
                                    hiddenEnd = row;
                                } else {
                                    if (hiddenStart >= 0) {
                                        info.hiddenRows.add(WorkbookScan.range(hiddenStart, hiddenEnd));
                                    }
                                    hiddenStart = row;
                                    hiddenEnd = row;
                                }
                            }
                        }
                        case "c" -> cell(xml, order, position);
                        case "col" -> {
                            if (isTrue(xml.getAttributeValue(null, "hidden"))) {
                                info.hiddenColumns.add(WorkbookScan.range(
                                        Integer.parseInt(xml.getAttributeValue(null, "min")) - 1,
                                        Integer.parseInt(xml.getAttributeValue(null, "max")) - 1));
                            }
                        }
                        case "mergeCell" -> info.merges.add(xml.getAttributeValue(null, "ref"));
                        case "sheetProtection" -> info.protectedSheet = isTrue(xml.getAttributeValue(null, "sheet"));
                        default -> {}
                    }
                }
            } finally {
                xml.close();
            }
            if (hiddenStart >= 0) info.hiddenRows.add(WorkbookScan.range(hiddenStart, hiddenEnd));
            order.finish();
        }

        private static boolean isTrue(@Nullable String flag) {
            return "1".equals(flag) || Boolean.parseBoolean(flag);
        }

        private void cell(XMLStreamReader xml, Notes order, int position) throws XMLStreamException, Rejected {
            String reference = xml.getAttributeValue(null, "r");
            CellAddress address = reference == null ? new CellAddress(row, column + 1) : new CellAddress(reference);
            row = address.getRow();
            column = address.getColumn();
            String kind = xml.getAttributeValue(null, "t");
            String style = xml.getAttributeValue(null, "s");
            Optional<String> formula = Optional.empty();
            String formulaType = "";
            String sharedIndex = "";
            var content = new StringBuilder();
            boolean cached = false;
            while (xml.hasNext()) {
                int event = xml.next();
                if (event == XMLStreamConstants.END_ELEMENT
                        && xml.getLocalName().equals("c")) break;
                if (event != XMLStreamConstants.START_ELEMENT) continue;
                switch (xml.getLocalName()) {
                    case "f" -> {
                        String declared = xml.getAttributeValue(null, "t");
                        formulaType = declared == null ? "" : declared;
                        String index = xml.getAttributeValue(null, "si");
                        sharedIndex = index == null ? "" : index;
                        formula = Optional.of(xml.getElementText());
                    }
                    case "v" -> {
                        cached = true;
                        content.append(xml.getElementText());
                    }
                    case "is" -> {
                        cached = true;
                        content.append(inline(xml));
                    }
                    default -> {}
                }
            }
            if (formula.isPresent() && formulaType.equals("shared") && !sharedIndex.isEmpty()) {
                int index = Integer.parseInt(sharedIndex);
                if (formula.get().isEmpty()) {
                    formula = shared.follow(index, address, position);
                } else {
                    shared.master(index, formula.get(), address);
                }
            }
            String raw = content.toString();
            var format = style == null ? null : styles.getStyleAt(Integer.parseInt(style));
            int formatIndex = format == null ? 0 : format.getDataFormat();
            String pattern = format == null ? WorkbookScan.BLANK_PATTERN : format.getDataFormatString();
            Value value = !cached
                    ? CellValues.EMPTY
                    : switch (kind == null ? "n" : kind) {
                        case "s" ->
                            CellValues.literal(
                                    Kind.STRING,
                                    strings.getItemAt(Integer.parseInt(raw.trim()))
                                            .getString());
                        case "str", "inlineStr" -> CellValues.literal(Kind.STRING, raw);
                        case "b" ->
                            CellValues.literal(
                                    Kind.BOOLEAN, Boolean.toString("1".equals(raw) || Boolean.parseBoolean(raw)));
                        case "e" -> CellValues.literal(Kind.ERROR, raw);
                        case "d" -> CellValues.literal(Kind.DATE, raw);
                        default ->
                            raw.isEmpty()
                                    ? CellValues.EMPTY
                                    : values.number(Double.parseDouble(raw), formatIndex, pattern);
                    };
            Origin origin = formula.isEmpty() ? Origin.VALUE : cached ? Origin.CACHED : Origin.NO_CACHE;
            Optional<Note> note = order.take(address);
            String formulaKind = formulaType;
            visitor.cell(new CellFacts(
                    address,
                    value,
                    origin,
                    formula,
                    note.map(Note::text),
                    note.map(Note::author),
                    pattern,
                    () -> style == null ? "" : "xf:" + style + ":" + pattern,
                    () -> formulaKind.isEmpty()
                            ? List.<Property>of()
                            : List.of(new Property("cell", "formulaKind", formulaKind))));
        }

        // Phonetic guide runs are annotations, never part of the cell's text.
        private static String inline(XMLStreamReader xml) throws XMLStreamException {
            var text = new StringBuilder();
            int phonetic = 0;
            while (xml.hasNext()) {
                int event = xml.next();
                if (event == XMLStreamConstants.END_ELEMENT) {
                    if (xml.getLocalName().equals("is")) break;
                    if (xml.getLocalName().equals("rPh")) phonetic--;
                } else if (event == XMLStreamConstants.START_ELEMENT) {
                    if (xml.getLocalName().equals("rPh")) {
                        phonetic++;
                    } else if (xml.getLocalName().equals("t") && phonetic == 0) {
                        text.append(xml.getElementText());
                    }
                }
            }
            return text.toString();
        }
    }
}
