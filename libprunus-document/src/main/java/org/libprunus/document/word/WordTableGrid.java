package org.libprunus.document.word;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.word.WordDocuments.Side;
import org.libprunus.document.word.WordDocuments.Structure;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

// A table planned as a logical grid: every cell has a start column and a span, whatever its physical row looks like.
final class WordTableGrid {
    private static final List<String> CELL_ORDER = List.of(
            "cnfStyle",
            "tcW",
            "gridSpan",
            "hMerge",
            "vMerge",
            "tcBorders",
            "shd",
            "noWrap",
            "tcMar",
            "textDirection",
            "tcFitText",
            "vAlign",
            "hideMark",
            "headers",
            "cellIns",
            "cellDel",
            "cellMerge",
            "tcPrChange");
    private static final List<String> ROW_ORDER = List.of(
            "cnfStyle",
            "divId",
            "gridBefore",
            "gridAfter",
            "wBefore",
            "wAfter",
            "cantSplit",
            "trHeight",
            "tblHeader",
            "tblCellSpacing",
            "jc",
            "hidden",
            "ins",
            "del",
            "trPrChange");

    record Slot(Element cell, int start, int span, boolean continued) {
        int end() {
            return start + span;
        }
    }

    record Outcome(List<String> synchronizedRanges, List<String> unsynchronizedRanges) {}

    private final WordXml xml;
    private final Element table;
    private final List<Element> rows = new ArrayList<>();
    private final List<List<Slot>> grid = new ArrayList<>();

    WordTableGrid(WordXml xml, Element table) throws Rejected {
        this.xml = xml;
        this.table = table;
        rebuild();
    }

    private void rebuild() throws Rejected {
        rows.clear();
        grid.clear();
        rows.addAll(xml.children(table, "tr"));
        for (Element row : rows) {
            var slots = new ArrayList<Slot>();
            int column = gridBefore(row);
            for (Element cell : xml.children(row, "tc")) {
                int span = span(cell);
                slots.add(new Slot(cell, column, span, continued(cell)));
                column += span;
            }
            grid.add(slots);
        }
    }

    private int gridBefore(Element row) throws Rejected {
        Element properties = xml.child(row, "trPr");
        Element before = properties == null ? null : xml.child(properties, "gridBefore");
        return before == null ? 0 : integer(before, 0);
    }

    private int span(Element cell) throws Rejected {
        Element properties = xml.child(cell, "tcPr");
        Element span = properties == null ? null : xml.child(properties, "gridSpan");
        return span == null ? 1 : integer(span, 1);
    }

    private boolean continued(Element cell) {
        Element properties = xml.child(cell, "tcPr");
        Element merge = properties == null ? null : xml.child(properties, "vMerge");
        return merge != null && !xml.value(merge).equals("restart");
    }

    // A malformed span is a malformed document, not an address.
    private int integer(Element element, int minimum) throws Rejected {
        try {
            int parsed = Integer.parseInt(xml.value(element).trim());
            if (parsed < minimum) throw new Rejected(Reason.FORMAT);
            return parsed;
        } catch (NumberFormatException malformed) {
            throw new Rejected(Reason.FORMAT);
        }
    }

    int columns() {
        int columns = 0;
        for (List<Slot> slots : grid) {
            if (!slots.isEmpty()) columns = Math.max(columns, slots.getLast().end());
        }
        Element declared = xml.child(table, "tblGrid");
        return Math.max(
                columns,
                declared == null ? 0 : xml.children(declared, "gridCol").size());
    }

    int rowCount() {
        return rows.size();
    }

    int rowOf(Element cell) throws Rejected {
        int row = rows.indexOf(cell.getParentNode());
        if (row < 0) throw new Rejected(Reason.ADDRESS);
        return row;
    }

    Slot slot(Element cell) throws Rejected {
        for (Slot slot : grid.get(rowOf(cell))) {
            if (slot.cell() == cell) return slot;
        }
        throw new Rejected(Reason.ADDRESS);
    }

    @Nullable
    private Slot covering(int row, int column) {
        if (row < 0 || row >= grid.size()) return null;
        for (Slot slot : grid.get(row)) {
            if (column >= slot.start() && column < slot.end()) return slot;
        }
        return null;
    }

    private Element ordered(Element properties, String name, List<String> order) {
        Element existing = xml.child(properties, name);
        if (existing != null) return existing;
        return place(properties, xml.create(properties, name), order);
    }

    private Element place(Element properties, Element created, List<String> order) {
        int own = order.indexOf(xml.name(created));
        Node successor = null;
        for (Element child : WordXml.elements(properties)) {
            if (order.indexOf(xml.name(child)) > own) {
                successor = child;
                break;
            }
        }
        properties.insertBefore(created, successor);
        return created;
    }

    private Element cellProperties(Element cell) {
        return xml.property(cell, "tcPr");
    }

    private Element rowProperties(Element row) {
        Element existing = xml.child(row, "trPr");
        if (existing != null) return existing;
        Element created = xml.create(row, "trPr");
        Node anchor = null;
        for (Element child : WordXml.elements(row)) {
            if (xml.is(child, "tc")) {
                anchor = child;
                break;
            }
        }
        row.insertBefore(created, anchor);
        return created;
    }

    Outcome apply(
            Structure action, Element cell, int rowCount, int columnCount, Side side, @Nullable WordRevisions tracked)
            throws Rejected {
        Slot own = slot(cell);
        int row = rowOf(cell);
        boolean adjacent = side == Side.BEFORE || side == Side.AFTER;
        switch (action) {
            case INSERT_ROW -> {
                if (!adjacent) throw new Rejected(Reason.ADDRESS);
                for (int index = 0; index < rowCount; index++) insertRow(row, side, tracked);
            }
            case DELETE_ROW -> deleteRows(row, rowCount, tracked);
            case INSERT_COLUMN -> {
                if (!adjacent) throw new Rejected(Reason.ADDRESS);
                insertColumns(side == Side.AFTER ? own.end() : own.start(), columnCount, tracked);
            }
            case DELETE_COLUMN -> deleteColumns(own.start(), columnCount, tracked);
            case MERGE -> {
                if (tracked != null) throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
                merge(row, own.start(), rowCount, columnCount);
            }
            case SPLIT -> {
                if (tracked != null) throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
                split(row, own);
            }
        }
        rebuild();
        boolean merged = action == Structure.MERGE || action == Structure.SPLIT;
        Element root = table.getOwnerDocument().getDocumentElement();
        boolean fields = !xml.descendants(root, "instrText").isEmpty()
                || !xml.descendants(root, "fldSimple").isEmpty();
        return new Outcome(
                List.of(merged ? "merged cells" : "table grid"),
                fields ? List.of("table field references") : List.of());
    }

    private Element blankCell(Element reference, boolean continuation) {
        Element created = (Element) reference.cloneNode(false);
        Element properties = xml.child(reference, "tcPr");
        if (properties != null) {
            Element copy = (Element) properties.cloneNode(true);
            for (String name :
                    List.of("gridSpan", "vMerge", "hMerge", "tcPrChange", "cellIns", "cellDel", "cellMerge")) {
                for (Element stale : xml.children(copy, name)) copy.removeChild(stale);
            }
            created.appendChild(copy);
        }
        if (continuation) ordered(cellProperties(created), "vMerge", CELL_ORDER);
        created.appendChild(xml.create(created, "p"));
        return created;
    }

    private void insertRow(int row, Side side, @Nullable WordRevisions tracked) {
        Element reference = rows.get(row);
        Element created = (Element) reference.cloneNode(false);
        Element properties = xml.child(reference, "trPr");
        if (properties != null) {
            Element copy = (Element) properties.cloneNode(true);
            for (String name : List.of("ins", "del", "trPrChange")) {
                for (Element stale : xml.children(copy, name)) copy.removeChild(stale);
            }
            created.appendChild(copy);
        }
        int below = side == Side.AFTER ? row + 1 : row;
        for (Slot slot : grid.get(row)) {
            Slot neighbour = covering(below, slot.start());
            Element blank = blankCell(slot.cell(), neighbour != null && neighbour.continued());
            if (slot.span() > 1) {
                xml.set(ordered(cellProperties(blank), "gridSpan", CELL_ORDER), "val", Integer.toString(slot.span()));
            }
            created.appendChild(blank);
        }
        if (tracked != null) {
            Element rowProperties = rowProperties(created);
            place(rowProperties, tracked.change(rowProperties, "ins"), ROW_ORDER);
        }
        reference.getParentNode().insertBefore(created, side == Side.AFTER ? reference.getNextSibling() : reference);
    }

    private void deleteRows(int first, int count, @Nullable WordRevisions tracked) throws Rejected {
        int last = first + count;
        if (count < 1 || last > rows.size()) throw new Rejected(Reason.ADDRESS);
        if (count >= rows.size()) throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
        if (tracked == null) {
            for (int row = first; row < last; row++) {
                for (Slot slot : grid.get(row)) {
                    if (slot.continued() || !hasMerge(slot.cell())) continue;
                    int below = row + 1;
                    Slot heir = covering(below, slot.start());
                    while (heir != null && heir.continued() && below < last) {
                        below++;
                        heir = covering(below, slot.start());
                    }
                    if (heir != null && heir.continued()) inherit(heir.cell(), slot.cell());
                }
            }
        }
        for (int row = last - 1; row >= first; row--) {
            Element target = rows.get(row);
            if (tracked == null) {
                target.getParentNode().removeChild(target);
            } else {
                Element properties = rowProperties(target);
                place(properties, tracked.change(properties, "del"), ROW_ORDER);
                for (Element run : xml.descendants(target, "r")) {
                    if (!xml.is(run.getParentNode(), "del")) tracked.delete(run);
                }
            }
        }
    }

    private boolean hasMerge(Element cell) {
        Element properties = xml.child(cell, "tcPr");
        return properties != null && xml.child(properties, "vMerge") != null;
    }

    // The cell below becomes the origin of the merge and keeps a deep copy of what the removed origin held.
    private void inherit(Element heir, Element origin) {
        for (Element paragraph : xml.children(heir, "p")) heir.removeChild(paragraph);
        for (Node child = origin.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (!xml.is(child, "tcPr")) heir.appendChild(child.cloneNode(true));
        }
        Element merge = xml.child(cellProperties(heir), "vMerge");
        if (merge != null) xml.set(merge, "val", "restart");
    }

    private void insertColumns(int boundary, int count, @Nullable WordRevisions tracked) throws Rejected {
        for (int row = 0; row < rows.size(); row++) {
            Element rowElement = rows.get(row);
            Slot inside = null;
            Slot following = null;
            Slot preceding = null;
            for (Slot slot : grid.get(row)) {
                if (boundary > slot.start() && boundary < slot.end()) inside = slot;
                if (slot.start() >= boundary && following == null) following = slot;
                if (slot.end() <= boundary) preceding = slot;
            }
            if (inside != null) {
                xml.set(
                        ordered(cellProperties(inside.cell()), "gridSpan", CELL_ORDER),
                        "val",
                        Integer.toString(inside.span() + count));
                continue;
            }
            int before = gridBefore(rowElement);
            if (preceding == null && before > 0 && boundary <= before) {
                xml.set(
                        ordered(rowProperties(rowElement), "gridBefore", ROW_ORDER),
                        "val",
                        Integer.toString(before + count));
                continue;
            }
            Slot reference = following != null ? following : preceding;
            if (reference == null) throw new Rejected(Reason.FORMAT);
            for (int index = 0; index < count; index++) {
                Element blank = blankCell(reference.cell(), false);
                if (tracked != null) {
                    Element properties = cellProperties(blank);
                    place(properties, tracked.change(properties, "cellIns"), CELL_ORDER);
                }
                rowElement.insertBefore(blank, following == null ? null : following.cell());
            }
        }
        Element declared = xml.child(table, "tblGrid");
        if (declared == null) return;
        List<Element> columns = xml.children(declared, "gridCol");
        if (columns.isEmpty()) return;
        Element reference = columns.get(Math.min(Math.max(boundary, 1) - 1, columns.size() - 1));
        Node anchor = boundary >= columns.size() ? null : columns.get(boundary);
        for (int index = 0; index < count; index++) declared.insertBefore(reference.cloneNode(true), anchor);
    }

    private void deleteColumns(int first, int count, @Nullable WordRevisions tracked) throws Rejected {
        int last = first + count;
        if (count < 1 || last > columns()) throw new Rejected(Reason.ADDRESS);
        if (first == 0 && last >= columns()) throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
        for (List<Slot> slots : grid) {
            for (Slot slot : slots) {
                int overlap = Math.min(slot.end(), last) - Math.max(slot.start(), first);
                if (overlap <= 0) continue;
                if (tracked != null) {
                    Element properties = cellProperties(slot.cell());
                    place(properties, tracked.change(properties, "cellDel"), CELL_ORDER);
                } else if (overlap >= slot.span()) {
                    slot.cell().getParentNode().removeChild(slot.cell());
                } else {
                    Element properties = cellProperties(slot.cell());
                    Element spanElement = ordered(properties, "gridSpan", CELL_ORDER);
                    int remaining = slot.span() - overlap;
                    if (remaining == 1) {
                        properties.removeChild(spanElement);
                    } else {
                        xml.set(spanElement, "val", Integer.toString(remaining));
                    }
                }
            }
        }
        Element declared = xml.child(table, "tblGrid");
        if (declared == null || tracked != null) return;
        List<Element> columns = xml.children(declared, "gridCol");
        for (int index = Math.min(last, columns.size()) - 1; index >= first; index--) {
            declared.removeChild(columns.get(index));
        }
    }

    private void merge(int firstRow, int firstColumn, int rowSpan, int columnSpan) throws Rejected {
        if (rowSpan < 1 || columnSpan < 1 || rowSpan * columnSpan < 2) throw new Rejected(Reason.ADDRESS);
        int lastRow = firstRow + rowSpan;
        int lastColumn = firstColumn + columnSpan;
        if (lastRow > rows.size() || lastColumn > columns()) throw new Rejected(Reason.ADDRESS);
        for (int row = firstRow; row < lastRow; row++) {
            for (Slot slot : grid.get(row)) {
                boolean inside = slot.start() >= firstColumn && slot.end() <= lastColumn;
                boolean outside = slot.end() <= firstColumn || slot.start() >= lastColumn;
                if (!inside && !outside) throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
            }
        }
        Slot origin = covering(firstRow, firstColumn);
        if (origin == null || origin.start() != firstColumn) throw new Rejected(Reason.ADDRESS);
        for (int row = firstRow; row < lastRow; row++) {
            boolean head = true;
            for (Slot slot : grid.get(row)) {
                if (slot.start() < firstColumn || slot.end() > lastColumn) continue;
                if (slot.cell() != origin.cell()) appendContent(origin.cell(), slot.cell());
                if (!head) {
                    slot.cell().getParentNode().removeChild(slot.cell());
                    continue;
                }
                head = false;
                Element properties = cellProperties(slot.cell());
                if (columnSpan > 1) {
                    xml.set(ordered(properties, "gridSpan", CELL_ORDER), "val", Integer.toString(columnSpan));
                }
                if (rowSpan > 1) {
                    Element merge = ordered(properties, "vMerge", CELL_ORDER);
                    if (row == firstRow) {
                        xml.set(merge, "val", "restart");
                    } else {
                        merge.removeAttributeNS(xml.namespace(), "val");
                        merge.removeAttribute("val");
                    }
                }
                if (row > firstRow) clear(slot.cell());
            }
        }
    }

    private void appendContent(Element target, Element source) {
        for (Element paragraph : xml.children(source, "p")) {
            if (!isBlank(paragraph)) target.appendChild(paragraph.cloneNode(true));
        }
    }

    private boolean isBlank(Element paragraph) {
        return xml.descendants(paragraph, "t").isEmpty()
                && xml.descendants(paragraph, "tab").isEmpty()
                && xml.descendants(paragraph, "br").isEmpty();
    }

    private void clear(Element cell) {
        for (Element child : WordXml.elements(cell)) {
            if (!xml.is(child, "tcPr")) cell.removeChild(child);
        }
        cell.appendChild(xml.create(cell, "p"));
    }

    private void split(int row, Slot origin) throws Rejected {
        boolean vertical = hasMerge(origin.cell()) && !origin.continued();
        if (origin.span() == 1 && !vertical) throw new Rejected(Reason.ADDRESS);
        int last = row;
        while (vertical && last + 1 < rows.size()) {
            Slot below = covering(last + 1, origin.start());
            if (below == null || !below.continued()) break;
            last++;
        }
        for (int current = row; current <= last; current++) {
            Slot slot = covering(current, origin.start());
            if (slot == null) throw new Rejected(Reason.FORMAT);
            Element properties = xml.child(slot.cell(), "tcPr");
            if (properties != null) {
                for (String name : List.of("gridSpan", "vMerge")) {
                    for (Element merge : xml.children(properties, name)) properties.removeChild(merge);
                }
            }
            for (int index = 1; index < slot.span(); index++) {
                slot.cell()
                        .getParentNode()
                        .insertBefore(blankCell(slot.cell(), false), slot.cell().getNextSibling());
            }
        }
    }
}
