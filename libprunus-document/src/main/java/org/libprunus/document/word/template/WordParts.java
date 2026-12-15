package org.libprunus.document.word.template;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.structure.content.WordAnchor;
import org.libprunus.document.word.structure.content.WordElement;
import org.libprunus.document.word.structure.content.WordParagraphs;
import org.libprunus.document.word.structure.content.WordParagraphs.Wrappers;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtBlock;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTbl;

final class WordParts {
    sealed interface Extent permits ListParagraph, Paragraphs, SingleRow, Rows {}

    record ListParagraph(XWPFParagraph paragraph) implements Extent {}

    record Markers<T>(T start, T end) {}

    record Paragraphs(IBody body, XWPFParagraph start, List<Piece> pieces, XWPFParagraph end) implements Extent {}

    record SingleRow(XWPFTable table, XWPFTableRow row, List<XWPFTableCell> slice) implements Extent {}

    record Rows(XWPFTable table, Markers<XWPFTableRow> markers) implements Extent {}

    @FunctionalInterface
    interface Filler {
        void fill(CTP prototype, XWPFParagraph copy, WordValues item);

        default boolean stopped() {
            return Thread.currentThread().isInterrupted();
        }
    }

    private record Twins<T>(T prototype, T copy) {}

    private record Fill(WordValues item, Filler filler, WordRepeatReferences.@Nullable Copy references) {
        void remap(XmlObject copy) {
            if (references != null) references.rewrite(copy);
        }

        void zip(Twins<List<XWPFParagraph>> twins) {
            for (int index = 0; index < twins.prototype().size(); index++) {
                filler.fill(twins.prototype().get(index).getCTP(), twins.copy().get(index), item);
            }
        }
    }

    sealed interface Piece permits ParagraphPiece, TablePiece, RawPiece {}

    record ParagraphPiece(XWPFParagraph paragraph) implements Piece {}

    record TablePiece(XWPFTable table, List<XWPFParagraph> paragraphs) implements Piece {}

    record RawPiece(XmlObject element, List<XWPFParagraph> paragraphs) implements Piece {}

    // Copies go in as XML in front of the anchor row and are wrapped afterwards; the table's own list of rows is not
    // updated, so it still holds exactly the rows that were there before.
    private static final class RowInsertion implements AutoCloseable {
        private final XWPFTable table;
        private final XmlCursor cursor;

        RowInsertion(XWPFTable table, XWPFTableRow anchor) {
            this.table = table;
            this.cursor = anchor.getCtRow().newCursor();
        }

        void placeholder(XWPFTableRow prototype, String literal) {
            var row = (CTRow) WordAnchor.insertEmptyBefore(cursor, "tr");
            boolean first = true;
            for (var cell : prototype.getTableCells()) {
                placeholderCell(cell, row.addNewTc(), first, literal);
                first = false;
            }
            if (first) WordRunText.appendText(row.addNewTc().addNewP().addNewR(), literal);
        }

        XWPFTableRow copyOf(XWPFTableRow prototype) {
            try (XmlCursor source = prototype.getCtRow().newCursor()) {
                source.copyXml(cursor);
            }
            cursor.toPrevSibling();
            CTRow copy = (CTRow) cursor.getObject();
            cursor.toNextSibling();
            return new XWPFTableRow(copy, table);
        }

        @Override
        public void close() {
            cursor.close();
        }
    }

    private WordParts() {}

    /** {@code bodies} holds the paragraph and table wrappers of each body, built once however many parts it holds. */
    static @Nullable Extent locate(Markers<XWPFParagraph> markers, Map<IBody, Wrappers> bodies) {
        IBody startBody = markers.start().getBody();
        IBody endBody = markers.end().getBody();
        if (startBody == endBody) {
            List<XmlObject> between = siblingsBetween(markers);
            if (between == null) {
                return null;
            }
            Wrappers wrappers = bodies.computeIfAbsent(startBody, Wrappers::of);
            return new Paragraphs(startBody, markers.start(), piecesOf(between, startBody, wrappers), markers.end());
        }
        if (startBody instanceof XWPFTableCell startCell && endBody instanceof XWPFTableCell endCell) {
            XWPFTableRow startRow = startCell.getTableRow();
            XWPFTableRow endRow = endCell.getTableRow();
            if (startRow == endRow) {
                var cells = startRow.getTableCells();
                int first = cells.indexOf(startCell);
                int last = cells.indexOf(endCell);
                return new SingleRow(startRow.getTable(), startRow, List.copyOf(cells.subList(first, last + 1)));
            }
            if (startRow.getTable() == endRow.getTable()) {
                return new Rows(startRow.getTable(), new Markers<>(startRow, endRow));
            }
        }
        return null;
    }

    static boolean rowHoldsOnly(XWPFTableRow row, XWPFParagraph marker) {
        for (XWPFTableCell cell : row.getTableCells()) {
            for (IBodyElement element : cell.getBodyElements()) {
                if (element != marker && !isBlank(element)) {
                    return false;
                }
            }
        }
        return true;
    }

    static boolean outsideSpanHoldsOnly(XWPFTableRow row, Markers<XWPFParagraph> markers) {
        boolean inside = false;
        for (XWPFTableCell cell : row.getTableCells()) {
            for (IBodyElement element : cell.getBodyElements()) {
                if (element == markers.start()) {
                    inside = true;
                } else if (element == markers.end()) {
                    inside = false;
                } else if (!inside && !isBlank(element)) {
                    return false;
                }
            }
        }
        return true;
    }

    static List<CTP> owned(Extent extent) {
        List<CTP> owned = new ArrayList<>();
        switch (extent) {
            case ListParagraph list -> owned.add(list.paragraph().getCTP());
            case Paragraphs span -> {
                owned.add(span.start().getCTP());
                for (Piece piece : span.pieces()) {
                    switch (piece) {
                        case ParagraphPiece paragraph ->
                            owned.add(paragraph.paragraph().getCTP());
                        case TablePiece table -> addAll(owned, table.paragraphs());
                        case RawPiece raw -> addAll(owned, raw.paragraphs());
                    }
                }
                owned.add(span.end().getCTP());
            }
            case SingleRow single -> addAll(owned, WordParagraphs.paragraphsOf(single.row()));
            case Rows rows -> {
                List<XWPFTableRow> all = rows.table().getRows();
                int first = all.indexOf(rows.markers().start());
                for (XWPFTableRow row :
                        all.subList(first, all.indexOf(rows.markers().end()) + 1)) {
                    addAll(owned, WordParagraphs.paragraphsOf(row));
                }
            }
        }
        return owned;
    }

    static void expand(
            Extent extent,
            List<WordValues> items,
            Filler filler,
            Map<WordValues, WordRepeatReferences.Copy> references) {
        switch (extent) {
            case ListParagraph list -> {
                var anchor = new WordAnchor(list.paragraph());
                for (var item : items) {
                    if (filler.stopped()) return;
                    if (item.hiddenRow()) placeholder(anchor, item.hiddenText());
                    else
                        copy(
                                new ParagraphPiece(list.paragraph()),
                                anchor,
                                new Fill(item, filler, references.get(item)));
                }
                WordParagraphs.remove(list.paragraph());
            }
            case Paragraphs span -> expandParagraphs(span, items, filler, references);
            case SingleRow single -> expandSingleRow(single, items, filler, references);
            case Rows rows -> expandRows(rows, items, filler, references);
        }
    }

    private static void placeholder(WordAnchor anchor, String literal) {
        try (var cursor = anchor.paragraph().getCTP().newCursor()) {
            var paragraph = (CTP) WordAnchor.insertEmptyBefore(cursor, "p");
            WordRunText.appendText(paragraph.addNewR(), literal);
        }
    }

    private static void expandParagraphs(
            Paragraphs span,
            List<WordValues> items,
            Filler filler,
            Map<WordValues, WordRepeatReferences.Copy> references) {
        WordAnchor anchor = new WordAnchor(span.end());
        for (WordValues item : items) {
            if (filler.stopped()) return;
            if (item.hiddenRow()) {
                placeholder(anchor, item.hiddenText());
                continue;
            }
            Fill fill = new Fill(item, filler, references.get(item));
            for (Piece piece : span.pieces()) {
                if (filler.stopped()) return;
                copy(piece, anchor, fill);
            }
        }
        removeSpan(span);
    }

    private static void removeSpan(Paragraphs span) {
        List<XWPFParagraph> paragraphs = new ArrayList<>(span.pieces().size() + 2);
        List<XWPFTable> tables = new ArrayList<>();
        paragraphs.add(span.start());
        for (Piece piece : span.pieces()) {
            switch (piece) {
                case ParagraphPiece paragraph -> paragraphs.add(paragraph.paragraph());
                case TablePiece table -> tables.add(table.table());
                case RawPiece raw -> WordParagraphs.removeXml(raw.element());
            }
        }
        paragraphs.add(span.end());
        WordParagraphs.removeAll(span.body(), paragraphs, tables);
    }

    private static List<Piece> piecesOf(List<XmlObject> elements, IBody body, Wrappers wrappers) {
        List<Piece> pieces = new ArrayList<>(elements.size());
        for (XmlObject element : elements) {
            pieces.add(
                    switch (element) {
                        case CTP paragraph -> new ParagraphPiece(wrappers.paragraph(paragraph));
                        case CTTbl table -> {
                            XWPFTable wrapper = wrappers.table(table);
                            yield new TablePiece(wrapper, WordParagraphs.paragraphsOf(wrapper));
                        }
                        case CTSdtBlock control -> new RawPiece(control, WordParagraphs.paragraphsOf(body, control));
                        default -> new RawPiece(element, List.of());
                    });
        }
        return pieces;
    }

    private static void copy(Piece piece, WordAnchor anchor, Fill fill) {
        switch (piece) {
            case ParagraphPiece paragraph -> {
                var copy = anchor.copyOf(paragraph.paragraph());
                fill.remap(copy.getCTP());
                fill.filler().fill(paragraph.paragraph().getCTP(), copy, fill.item());
            }
            case TablePiece table -> {
                var copy = anchor.copyOf(table.table());
                fill.remap(copy.getCTTbl());
                fill.zip(new Twins<>(table.paragraphs(), WordParagraphs.paragraphsOf(copy)));
            }
            case RawPiece raw -> {
                XmlObject copy = anchor.copyXml(raw.element());
                fill.remap(copy);
                if (!raw.paragraphs().isEmpty()) {
                    IBody body = anchor.paragraph().getBody();
                    fill.zip(new Twins<>(raw.paragraphs(), WordParagraphs.paragraphsOf(body, (CTSdtBlock) copy)));
                }
            }
        }
    }

    private static void expandCellSlice(
            SingleRow single,
            List<WordValues> items,
            Filler filler,
            Map<WordValues, WordRepeatReferences.Copy> references) {
        var cells = single.slice();
        try (var anchor = cells.getFirst().getCTTc().newCursor()) {
            for (var item : items) {
                if (filler.stopped()) return;
                var fill = new Fill(item, filler, references.get(item));
                for (var cell : cells) {
                    if (item.hiddenRow()) {
                        var target = (org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTc)
                                WordAnchor.insertEmptyBefore(anchor, "tc");
                        placeholderCell(cell, target, cell == cells.getFirst(), item.hiddenText());
                    } else {
                        try (var source = cell.getCTTc().newCursor()) {
                            source.copyXml(anchor);
                        }
                        anchor.toPrevSibling();
                        var xml = (org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTc) anchor.getObject();
                        anchor.toNextSibling();
                        fill.remap(xml);
                        var copy = new XWPFTableCell(
                                xml, single.row(), single.table().getBody());
                        fill.zip(new Twins<>(WordParagraphs.paragraphsOf(cell), WordParagraphs.paragraphsOf(copy)));
                    }
                }
            }
        }
        for (var cell : cells) WordParagraphs.removeXml(cell.getCTTc());
    }

    private static void placeholderCell(
            XWPFTableCell cell,
            org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTc target,
            boolean first,
            String literal) {
        var properties = cell.getCTTc().getTcPr();
        if (properties != null && properties.isSetGridSpan()) {
            target.addNewTcPr().setGridSpan(properties.getGridSpan());
        }
        var paragraph = target.addNewP();
        if (first) WordRunText.appendText(paragraph.addNewR(), literal);
    }

    private static void expandSingleRow(
            SingleRow single,
            List<WordValues> items,
            Filler filler,
            Map<WordValues, WordRepeatReferences.Copy> references) {
        if (items.stream().anyMatch(WordValues::hiddenRow)) {
            expandCellSlice(single, items, filler, references);
            return;
        }
        XWPFTable table = single.table();
        List<XWPFParagraph> prototypes = WordParagraphs.paragraphsOf(single.row());
        int index = table.getRows().indexOf(single.row());
        try (RowInsertion insertion = new RowInsertion(table, single.row())) {
            for (WordValues item : items) {
                if (filler.stopped()) return;
                XWPFTableRow copy = insertion.copyOf(single.row());
                var fill = new Fill(item, filler, references.get(item));
                fill.remap(copy.getCtRow());
                fill.zip(new Twins<>(prototypes, WordParagraphs.paragraphsOf(copy)));
            }
        }
        removeRows(table, index, index, items.isEmpty());
    }

    private static void expandRows(
            Rows rows, List<WordValues> items, Filler filler, Map<WordValues, WordRepeatReferences.Copy> references) {
        XWPFTable table = rows.table();
        List<XWPFTableRow> all = table.getRows();
        int first = all.indexOf(rows.markers().start());
        int last = all.indexOf(rows.markers().end());
        List<XWPFTableRow> inner = new ArrayList<>(all.subList(first + 1, last));
        List<List<XWPFParagraph>> prototypes = new ArrayList<>(inner.size());
        for (XWPFTableRow row : inner) {
            prototypes.add(WordParagraphs.paragraphsOf(row));
        }
        try (RowInsertion insertion = new RowInsertion(table, rows.markers().end())) {
            for (WordValues item : items) {
                if (filler.stopped()) return;
                if (item.hiddenRow()) {
                    insertion.placeholder(rows.markers().start(), item.hiddenText());
                    continue;
                }
                Fill fill = new Fill(item, filler, references.get(item));
                for (int index = 0; index < inner.size(); index++) {
                    XWPFTableRow copy = insertion.copyOf(inner.get(index));
                    fill.remap(copy.getCtRow());
                    fill.zip(new Twins<>(prototypes.get(index), WordParagraphs.paragraphsOf(copy)));
                }
            }
        }
        removeRows(table, first, last, items.isEmpty());
    }

    // The rows go from the back so that every index still to come is unchanged; the table goes with its last row.
    private static void removeRows(XWPFTable table, int first, int last, boolean noCopies) {
        for (int index = last; index >= first; index--) {
            table.removeRow(index);
        }
        if (noCopies && table.getRows().isEmpty()) {
            WordParagraphs.remove(table);
        }
    }

    private static void addAll(List<CTP> owned, List<XWPFParagraph> paragraphs) {
        for (XWPFParagraph paragraph : paragraphs) {
            owned.add(paragraph.getCTP());
        }
    }

    private static @Nullable List<XmlObject> siblingsBetween(Markers<XWPFParagraph> markers) {
        List<XmlObject> between = new ArrayList<>();
        boolean closed = false;
        try (XmlCursor cursor = markers.start().getCTP().newCursor()) {
            while (!closed && cursor.toNextSibling()) {
                XmlObject sibling = cursor.getObject();
                closed = sibling == markers.end().getCTP();
                if (!closed) {
                    between.add(sibling);
                }
            }
        }
        return closed ? between : null;
    }

    private static boolean isBlank(IBodyElement element) {
        return switch (element) {
            case XWPFParagraph paragraph ->
                WordElement.holdsOnlyText(paragraph.getCTP())
                        && WordRunText.spans(paragraph.getRuns()).text().isBlank();
            case XWPFTable table ->
                table.getRows().stream()
                        .flatMap(row -> row.getTableCells().stream())
                        .flatMap(cell -> cell.getBodyElements().stream())
                        .allMatch(WordParts::isBlank);
            default -> false;
        };
    }
}
