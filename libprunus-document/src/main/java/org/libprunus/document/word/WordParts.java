package org.libprunus.document.word;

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
import org.libprunus.document.word.WordParagraphs.Wrappers;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtBlock;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTbl;

final class WordParts {
    sealed interface Extent permits Paragraphs, SingleRow, Rows {}

    record Markers<T>(T start, T end) {}

    record Paragraphs(IBody body, XWPFParagraph start, List<Piece> pieces, XWPFParagraph end) implements Extent {}

    record SingleRow(XWPFTable table, XWPFTableRow row) implements Extent {}

    record Rows(XWPFTable table, Markers<XWPFTableRow> markers) implements Extent {}

    @FunctionalInterface
    interface Filler {
        void fill(CTP prototype, XWPFParagraph copy, WordValues item);
    }

    private record Twins<T>(T prototype, T copy) {}

    private record Fill(WordValues item, Filler filler) {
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
                return new SingleRow(startRow.getTable(), startRow);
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

    static void expand(Extent extent, List<WordValues> items, Filler filler) {
        switch (extent) {
            case Paragraphs span -> expandParagraphs(span, items, filler);
            case SingleRow single -> expandSingleRow(single, items, filler);
            case Rows rows -> expandRows(rows, items, filler);
        }
    }

    private static void expandParagraphs(Paragraphs span, List<WordValues> items, Filler filler) {
        WordAnchor anchor = new WordAnchor(span.end());
        for (WordValues item : items) {
            Fill fill = new Fill(item, filler);
            for (Piece piece : span.pieces()) {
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
            case ParagraphPiece paragraph ->
                fill.filler().fill(paragraph.paragraph().getCTP(), anchor.copyOf(paragraph.paragraph()), fill.item());
            case TablePiece table ->
                fill.zip(new Twins<>(table.paragraphs(), WordParagraphs.paragraphsOf(anchor.copyOf(table.table()))));
            case RawPiece raw -> {
                XmlObject copy = anchor.copyXml(raw.element());
                if (!raw.paragraphs().isEmpty()) {
                    IBody body = anchor.paragraph().getBody();
                    fill.zip(new Twins<>(raw.paragraphs(), WordParagraphs.paragraphsOf(body, (CTSdtBlock) copy)));
                }
            }
        }
    }

    private static void expandSingleRow(SingleRow single, List<WordValues> items, Filler filler) {
        XWPFTable table = single.table();
        List<XWPFParagraph> prototypes = WordParagraphs.paragraphsOf(single.row());
        int index = table.getRows().indexOf(single.row());
        try (RowInsertion insertion = new RowInsertion(table, single.row())) {
            for (WordValues item : items) {
                XWPFTableRow copy = insertion.copyOf(single.row());
                new Fill(item, filler).zip(new Twins<>(prototypes, WordParagraphs.paragraphsOf(copy)));
            }
        }
        removeRows(table, index, index, items.isEmpty());
    }

    private static void expandRows(Rows rows, List<WordValues> items, Filler filler) {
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
                Fill fill = new Fill(item, filler);
                for (int index = 0; index < inner.size(); index++) {
                    XWPFTableRow copy = insertion.copyOf(inner.get(index));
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
