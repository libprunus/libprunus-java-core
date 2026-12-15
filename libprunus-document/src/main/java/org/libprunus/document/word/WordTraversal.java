package org.libprunus.document.word;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.OfficeIdentities.Category;
import org.libprunus.document.word.WordParts.Part;
import org.libprunus.document.word.WordParts.Role;
import org.libprunus.document.word.body.WordBodyChoices;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

// The deterministic walk that gives every addressable node its canonical slot.
final class WordTraversal {
    enum Kind {
        STORY,
        PARAGRAPH,
        TABLE,
        ROW,
        CELL,
        REVISION,
        COMMENT,
        SETTINGS,
        METADATA,
        REVISIONS;

        Category category() {
            return switch (this) {
                case STORY, CELL, COMMENT, SETTINGS, METADATA, REVISIONS -> Category.OBJECT;
                case PARAGRAPH -> Category.PARAGRAPH;
                case TABLE -> Category.TABLE;
                case ROW -> Category.ROW;
                case REVISION -> Category.REVISION;
            };
        }
    }

    record Entry(Kind kind, String slot, @Nullable Element element, String part, Role role) {}

    private static final Set<String> REVISIONS = Set.of(
            "ins",
            "del",
            "moveFrom",
            "moveTo",
            "rPrChange",
            "pPrChange",
            "sectPrChange",
            "tblPrChange",
            "tblPrExChange",
            "trPrChange",
            "tcPrChange",
            "tblGridChange",
            "numberingChange",
            "cellIns",
            "cellDel",
            "cellMerge");
    private static final Set<String> WRAPPERS = Set.of("ins", "del", "moveFrom", "moveTo");
    private static final Set<String> DESCENDED = Set.of(
            "tbl",
            "tr",
            "tc",
            "sdt",
            "sdtContent",
            "customXml",
            "smartTag",
            "hyperlink",
            "fldSimple",
            "pPr",
            "rPr",
            "r",
            "trPr",
            "tcPr",
            "tblPr",
            "sectPr",
            "dir",
            "bdo",
            "tblGrid");

    private final WordParts parts;
    private final WordXml xml;
    private final int maximumParagraphs;
    private final List<Entry> entries = new ArrayList<>();
    private int ordinal;
    private int paragraphs;

    private WordTraversal(WordParts parts, int maximumParagraphs) {
        this.parts = parts;
        this.xml = parts.xml();
        this.maximumParagraphs = maximumParagraphs;
    }

    static List<Entry> of(WordParts parts, int maximumParagraphs) throws Rejected {
        var traversal = new WordTraversal(parts, maximumParagraphs);
        traversal.run();
        return List.copyOf(traversal.entries);
    }

    private void run() throws Rejected {
        Element body = parts.body();
        story(body, parts.mainName(), Role.MAIN);
        for (Part part : orderedHeadersAndFooters(body)) {
            Document document = parts.document(part.name());
            if (document != null) story(document.getDocumentElement(), part.name(), part.role());
        }
        for (Part part : parts.parts()) {
            if (part.role() != Role.FOOTNOTES && part.role() != Role.ENDNOTES) continue;
            Document document = parts.document(part.name());
            if (document == null) continue;
            String note = part.role() == Role.FOOTNOTES ? "footnote" : "endnote";
            for (Element item : xml.children(document.getDocumentElement(), note)) {
                String type = xml.attribute(item, "type");
                if (type.isEmpty() || type.equals("normal")) story(item, part.name(), part.role());
            }
        }
        for (Part part : parts.parts()) {
            if (part.role() != Role.COMMENTS) continue;
            Document document = parts.document(part.name());
            if (document == null) continue;
            for (Element comment : xml.children(document.getDocumentElement(), "comment")) {
                add(Kind.COMMENT, comment, part.name(), Role.COMMENTS);
            }
        }
        var settings = parts.first(Role.SETTINGS);
        Document settingsDocument =
                settings.isPresent() ? parts.document(settings.get().name()) : null;
        add(
                Kind.SETTINGS,
                settingsDocument == null ? null : settingsDocument.getDocumentElement(),
                settings.isPresent() ? settings.get().name() : "settings",
                Role.SETTINGS);
        add(Kind.METADATA, null, "metadata", Role.CORE);
        add(Kind.REVISIONS, null, "revisions", Role.MAIN);
    }

    private List<Part> orderedHeadersAndFooters(Element body) {
        var ordered = new ArrayList<Part>();
        Map<String, Part> byIdentifier = new HashMap<>();
        for (Part part : parts.parts()) {
            if (part.role() == Role.HEADER || part.role() == Role.FOOTER) byIdentifier.put(part.relationshipId(), part);
        }
        for (String name : List.of("headerReference", "footerReference")) {
            for (Element reference : xml.descendants(body, name)) {
                String identifier = reference.getAttributeNS(WordXml.RELATIONSHIPS_NAMESPACE, "id");
                Part part = byIdentifier.get(identifier);
                if (part != null && !ordered.contains(part)) ordered.add(part);
            }
        }
        for (Part part : parts.parts()) {
            if ((part.role() == Role.HEADER || part.role() == Role.FOOTER) && !ordered.contains(part)) {
                ordered.add(part);
            }
        }
        return ordered;
    }

    private void add(Kind kind, @Nullable Element element, String part, Role role) {
        String tag = kind.name().toLowerCase(java.util.Locale.ROOT);
        String slot = OfficeIdentities.framed(tag, part, Integer.toString(ordinal++));
        entries.add(new Entry(kind, slot, element, part, role));
    }

    private void story(Element container, String part, Role role) throws Rejected {
        add(Kind.STORY, container, part, role);
        Deque<Element> stack = new ArrayDeque<>();
        push(container, stack);
        while (!stack.isEmpty()) {
            Element element = stack.pop();
            if (WordBodyChoices.COMPATIBILITY_NAMESPACE.equals(element.getNamespaceURI())
                    && "AlternateContent".equals(element.getLocalName())) {
                Element branch = WordBodyChoices.alternateBranch(element);
                if (branch != null) push(branch, stack);
                continue;
            }
            String name = xml.name(element);
            if (name.equals("p")) {
                if (++paragraphs > maximumParagraphs) throw new Rejected(Reason.PARAGRAPHS);
                add(Kind.PARAGRAPH, element, part, role);
                push(element, stack);
            } else if (REVISIONS.contains(name)) {
                add(Kind.REVISION, element, part, role);
                if (WRAPPERS.contains(name)) push(element, stack);
            } else if (name.equals("tbl")) {
                add(Kind.TABLE, element, part, role);
                push(element, stack);
            } else if (name.equals("tr")) {
                add(Kind.ROW, element, part, role);
                push(element, stack);
            } else if (name.equals("tc")) {
                add(Kind.CELL, element, part, role);
                push(element, stack);
            } else if (DESCENDED.contains(name)) {
                push(element, stack);
            }
        }
    }

    private static void push(Element parent, Deque<Element> stack) {
        List<Element> children = WordXml.elements(parent);
        for (int index = children.size() - 1; index >= 0; index--) stack.push(children.get(index));
    }
}
