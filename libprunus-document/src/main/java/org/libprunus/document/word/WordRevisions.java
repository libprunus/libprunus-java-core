package org.libprunus.document.word;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.word.WordTraversal.Entry;
import org.libprunus.document.word.WordTraversal.Kind;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

// Tracked changes: how they are written, and how accepting or rejecting one rewrites the tree.
final class WordRevisions {
    private static final Map<String, Restoration> RESTORATIONS = Map.of(
            "rPrChange", new Restoration("rPr", Set.of("ins", "del", "moveFrom", "moveTo")),
            "pPrChange", new Restoration("pPr", Set.of("rPr", "sectPr")),
            "sectPrChange", new Restoration("sectPr", Set.of("headerReference", "footerReference")),
            "tblPrChange", new Restoration("tblPr", Set.of()),
            "tblPrExChange", new Restoration("tblPrEx", Set.of()),
            "trPrChange", new Restoration("trPr", Set.of("ins", "del")),
            "tcPrChange", new Restoration("tcPr", Set.of("cellIns", "cellDel", "cellMerge")),
            "tblGridChange", new Restoration("tblGrid", Set.of()));

    private record Restoration(String inner, Set<String> kept) {}

    private final WordParts parts;
    private final WordXml xml;
    private long nextIdentifier = -1;

    WordRevisions(WordParts parts) {
        this.parts = parts;
        this.xml = parts.xml();
    }

    private long nextIdentifier() {
        if (nextIdentifier < 0) {
            long highest = 0;
            for (WordParts.Part part : parts.parts()) {
                Document document = parts.document(part.name());
                if (document == null) continue;
                var elements = document.getElementsByTagNameNS("*", "*");
                for (int index = 0; index < elements.getLength(); index++) {
                    Element element = (Element) elements.item(index);
                    String id = xml.attribute(element, "id");
                    if (!id.isEmpty() && id.length() < 18 && id.chars().allMatch(Character::isDigit)) {
                        highest = Math.max(highest, Long.parseLong(id));
                    }
                }
            }
            nextIdentifier = highest + 1;
        }
        return nextIdentifier++;
    }

    String identifier() {
        return Long.toString(nextIdentifier());
    }

    // Authorship and time are the caller's to supply; a missing author is written empty, never invented.
    Element change(Element context, String name) {
        Element change = xml.create(context, name);
        xml.set(change, "id", identifier());
        xml.set(change, "author", "");
        return change;
    }

    Element markProperties(Element paragraph) {
        Element properties = xml.child(paragraph, "pPr");
        if (properties == null) {
            properties = xml.create(paragraph, "pPr");
            paragraph.insertBefore(properties, paragraph.getFirstChild());
        }
        Element mark = xml.child(properties, "rPr");
        if (mark == null) {
            mark = xml.create(properties, "rPr");
            Node successor = null;
            for (Element child : WordXml.elements(properties)) {
                String name = xml.name(child);
                if (name.equals("sectPr") || name.equals("pPrChange")) {
                    successor = child;
                    break;
                }
            }
            properties.insertBefore(mark, successor);
        }
        return mark;
    }

    void markParagraph(Element paragraph, String kind) {
        Element mark = markProperties(paragraph);
        mark.insertBefore(change(mark, kind), mark.getFirstChild());
    }

    Element insertion(Element context) {
        return change(context, "ins");
    }

    // A deletion keeps the text it removes, so its text elements become deleted text.
    Element delete(Element run) {
        Node parent = run.getParentNode();
        Element deletion = change(run, "del");
        parent.insertBefore(deletion, run);
        deletion.appendChild(run);
        for (Element text : xml.descendants(run, "t")) rename(text, "delText");
        for (Element instruction : xml.descendants(run, "instrText")) rename(instruction, "delInstrText");
        return deletion;
    }

    private void rename(Element element, String name) {
        element.getOwnerDocument().renameNode(element, xml.namespace(), xml.prefix(element) + name);
    }

    // Targets are given in reverse document order, so a nested change is settled before the one around it.
    void resolve(List<Element> targets, boolean accept) {
        var movedNames = new HashSet<String>();
        for (Element target : expandMoves(targets)) {
            if (!WordXml.connected(target)) continue;
            String name = xml.name(target);
            if (name.startsWith("move")) movedNames.add(moveName(target));
            resolveOne(target, name, accept);
        }
        for (String moved : movedNames) removeMoveMarkers(moved);
    }

    static void resolveAll(WordParts view, boolean accept) throws Rejected {
        var targets = new ArrayList<Element>();
        for (Entry entry : WordTraversal.of(view, Integer.MAX_VALUE)) {
            Element element = entry.element();
            if (entry.kind() == Kind.REVISION && element != null) targets.add(element);
        }
        targets = new ArrayList<>(targets.reversed());
        new WordRevisions(view).resolve(targets, accept);
    }

    private void resolveOne(Element target, String name, boolean accept) {
        Element parent = (Element) target.getParentNode();
        String owner = xml.name(parent);
        boolean insertion = name.equals("ins") || name.equals("moveTo");
        boolean deletion = name.equals("del") || name.equals("moveFrom");
        if (insertion || deletion) {
            boolean keep = insertion == accept;
            if (owner.equals("rPr") && xml.is(parent.getParentNode(), "pPr")) {
                Element paragraph = (Element) parent.getParentNode().getParentNode();
                WordXml.remove(target);
                if (!keep) mergeIntoSuccessor(paragraph);
            } else if (owner.equals("trPr")) {
                Element row = (Element) parent.getParentNode();
                WordXml.remove(target);
                if (!keep) WordXml.remove(row);
            } else if (keep) {
                if (deletion) restoreText(target);
                WordXml.unwrap(target);
            } else {
                WordXml.remove(target);
            }
            return;
        }
        Restoration restoration = RESTORATIONS.get(name);
        if (restoration != null) {
            if (!accept) restore(target, parent, restoration);
            WordXml.remove(target);
            return;
        }
        switch (name) {
            case "cellIns" -> {
                WordXml.remove(target);
                if (!accept) removeCell(parent);
            }
            case "cellDel" -> {
                WordXml.remove(target);
                if (accept) removeCell(parent);
            }
            default -> WordXml.remove(target);
        }
    }

    private void restoreText(Element wrapper) {
        for (Element text : xml.descendants(wrapper, "delText")) rename(text, "t");
        for (Element instruction : xml.descendants(wrapper, "delInstrText")) rename(instruction, "instrText");
    }

    private void restore(Element change, Element parent, Restoration restoration) {
        Element old = xml.child(change, restoration.inner());
        for (Element child : WordXml.elements(parent)) {
            if (child != change && !restoration.kept().contains(xml.name(child))) parent.removeChild(child);
        }
        if (old == null) return;
        Node first = parent.getFirstChild();
        while (old.hasChildNodes()) parent.insertBefore(old.getFirstChild(), first);
    }

    private void removeCell(Element properties) {
        Node cell = properties.getParentNode();
        WordXml.remove(cell);
    }

    void mergeIntoSuccessor(Element paragraph) {
        Node next = paragraph.getNextSibling();
        while (next != null && !(next instanceof Element)) next = next.getNextSibling();
        if (!(next instanceof Element successor) || !xml.is(successor, "p")) return;
        Element properties = xml.child(paragraph, "pPr");
        Element target = xml.child(successor, "pPr");
        Element section = properties == null ? null : xml.child(properties, "sectPr");
        if (section != null) {
            if (target == null) {
                target = xml.create(successor, "pPr");
                successor.insertBefore(target, successor.getFirstChild());
            }
            if (xml.child(target, "sectPr") == null) target.appendChild(section);
        }
        Node anchor = target == null ? successor.getFirstChild() : target.getNextSibling();
        while (paragraph.hasChildNodes()) {
            Node child = paragraph.getFirstChild();
            if (child == properties) {
                paragraph.removeChild(child);
                continue;
            }
            successor.insertBefore(child, anchor);
        }
        paragraph.getParentNode().removeChild(paragraph);
    }

    private List<Element> expandMoves(List<Element> targets) {
        var all = new ArrayList<Element>(targets);
        for (Element target : targets) {
            String name = xml.name(target);
            if (!name.equals("moveFrom") && !name.equals("moveTo")) continue;
            for (Element partner : partners(target, name)) {
                if (!all.contains(partner)) all.add(partner);
            }
        }
        return all;
    }

    private String moveName(Element wrapper) {
        String start = xml.name(wrapper).equals("moveFrom") ? "moveFromRangeStart" : "moveToRangeStart";
        for (Node node = wrapper.getPreviousSibling(); node != null; node = node.getPreviousSibling()) {
            if (xml.is(node, start)) return xml.attribute((Element) node, "name");
            if (xml.is(node, "moveFrom") || xml.is(node, "moveTo")) break;
        }
        return "";
    }

    private List<Element> partners(Element wrapper, String name) {
        String moved = moveName(wrapper);
        var partners = new ArrayList<Element>();
        if (moved.isEmpty()) return partners;
        String otherStart = name.equals("moveFrom") ? "moveToRangeStart" : "moveFromRangeStart";
        String otherEnd = name.equals("moveFrom") ? "moveToRangeEnd" : "moveFromRangeEnd";
        String otherWrapper = name.equals("moveFrom") ? "moveTo" : "moveFrom";
        for (Element start : xml.descendants(wrapper.getOwnerDocument().getDocumentElement(), otherStart)) {
            if (!moved.equals(xml.attribute(start, "name")) || start == wrapper) continue;
            String id = xml.attribute(start, "id");
            for (Node node = start.getNextSibling(); node != null; node = node.getNextSibling()) {
                if (xml.is(node, otherEnd) && id.equals(xml.attribute((Element) node, "id"))) break;
                if (xml.is(node, otherWrapper)) partners.add((Element) node);
            }
        }
        return partners;
    }

    private void removeMoveMarkers(String moved) {
        if (moved.isEmpty()) return;
        Document document = parts.main();
        for (String family : List.of("moveFrom", "moveTo")) {
            for (Element start : xml.descendants(document.getDocumentElement(), family + "RangeStart")) {
                if (!moved.equals(xml.attribute(start, "name"))) continue;
                String id = xml.attribute(start, "id");
                for (Element end : xml.descendants(document.getDocumentElement(), family + "RangeEnd")) {
                    if (id.equals(xml.attribute(end, "id"))) {
                        WordXml.remove(end);
                        break;
                    }
                }
                WordXml.remove(start);
            }
        }
    }

    @Nullable
    Element paragraphOf(Element node) {
        for (Node current = node; current != null; current = current.getParentNode()) {
            if (xml.is(current, "p")) return (Element) current;
        }
        return null;
    }
}
