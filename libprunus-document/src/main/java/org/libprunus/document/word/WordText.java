package org.libprunus.document.word;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.body.WordBodyChoices;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

// One paragraph read as the joined text of its own runs, with the pieces and marks that locate every part of it.
final class WordText {
    enum MarkKind {
        INSERTED("inserted"),
        DELETED("deleted"),
        MOVED_FROM("moved_from"),
        MOVED_TO("moved_to"),
        HYPERLINK("hyperlink"),
        FIELD("field"),
        BOOKMARK("bookmark"),
        DRAWING("drawing"),
        TEXT_BOX("text_box"),
        COMMENT("comment"),
        FOOTNOTE("footnote"),
        ENDNOTE("endnote"),
        CONTROL("control"),
        HIDDEN("hidden"),
        PAGE_BREAK("page_break"),
        COLUMN_BREAK("column_break"),
        MATCH("match");

        private final String spelling;

        MarkKind(String spelling) {
            this.spelling = spelling;
        }

        String spelling() {
            return spelling;
        }
    }

    enum Kind {
        TEXT,
        TAB,
        BREAK
    }

    record Mark(MarkKind kind, int from, int to, String reference) {}

    record Piece(
            int from,
            int to,
            Kind kind,
            Element source,
            Element run,
            boolean deleted,
            boolean inserted,
            boolean hidden,
            boolean locked,
            int island) {
        boolean editable() {
            return !deleted && !locked;
        }
    }

    record RunSpan(int from, int to, Element run) {}

    record Model(
            String text,
            List<Piece> pieces,
            List<Mark> marks,
            List<RunSpan> runs,
            boolean markInserted,
            boolean markDeleted) {}

    private record State(boolean inserted, boolean deleted, boolean locked) {}

    private enum Field {
        INSTRUCTION,
        RESULT
    }

    private final WordParts parts;
    private final WordXml xml;
    private final Map<String, String> commentHandles;
    private final StringBuilder text = new StringBuilder();
    private final List<Piece> pieces = new ArrayList<>();
    private final List<Mark> marks = new ArrayList<>();
    private final List<RunSpan> runs = new ArrayList<>();
    private final Deque<Field> fields = new ArrayDeque<>();
    private final Deque<Integer> fieldStarts = new ArrayDeque<>();
    private final Map<String, Integer> openComments = new HashMap<>();
    private final Set<String> endedComments = new HashSet<>();
    private final String paragraphStyle;
    private int island;

    private WordText(WordParts parts, Map<String, String> commentHandles, String paragraphStyle) {
        this.parts = parts;
        this.xml = parts.xml();
        this.commentHandles = commentHandles;
        this.paragraphStyle = paragraphStyle;
    }

    static String paragraphStyle(WordXml xml, Element paragraph) {
        Element properties = xml.child(paragraph, "pPr");
        return properties == null ? "" : xml.value(xml.child(properties, "pStyle"));
    }

    static Model of(WordParts parts, Element paragraph, Map<String, String> commentHandles) {
        WordXml xml = parts.xml();
        var reader = new WordText(parts, commentHandles, paragraphStyle(xml, paragraph));
        reader.walk(paragraph, new State(false, false, false));
        Element properties = xml.child(paragraph, "pPr");
        Element markProperties = properties == null ? null : xml.child(properties, "rPr");
        boolean inserted = markProperties != null && xml.child(markProperties, "ins") != null;
        boolean deleted = markProperties != null && xml.child(markProperties, "del") != null;
        reader.marks.sort(Comparator.comparingInt(Mark::from).thenComparingInt(Mark::to));
        return new Model(
                reader.text.toString(),
                List.copyOf(reader.pieces),
                List.copyOf(reader.marks),
                List.copyOf(reader.runs),
                inserted,
                deleted);
    }

    private void walk(Element container, State state) {
        for (Node node = container.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element child)) continue;
            if (WordBodyChoices.COMPATIBILITY_NAMESPACE.equals(child.getNamespaceURI())
                    && "AlternateContent".equals(child.getLocalName())) {
                Element branch = WordBodyChoices.alternateBranch(child);
                if (branch != null) walk(branch, state);
                continue;
            }
            switch (xml.name(child)) {
                case "r" -> run(child, state);
                case "ins" -> wrap(child, new State(true, state.deleted(), state.locked()), MarkKind.INSERTED, "");
                case "moveTo" -> wrap(child, new State(true, state.deleted(), state.locked()), MarkKind.MOVED_TO, "");
                case "del" -> wrap(child, new State(state.inserted(), true, state.locked()), MarkKind.DELETED, "");
                case "moveFrom" ->
                    wrap(child, new State(state.inserted(), true, state.locked()), MarkKind.MOVED_FROM, "");
                case "hyperlink" -> wrap(child, state, MarkKind.HYPERLINK, hyperlink(child));
                case "fldSimple" ->
                    wrap(
                            child,
                            new State(state.inserted(), state.deleted(), true),
                            MarkKind.FIELD,
                            xml.attribute(child, "instr"));
                case "sdt" -> control(child, state);
                case "smartTag", "customXml", "dir", "bdo" -> wrap(child, state, null, "");
                case "bookmarkStart" ->
                    marks.add(new Mark(MarkKind.BOOKMARK, text.length(), text.length(), xml.attribute(child, "name")));
                case "commentRangeStart" -> openComments.put(xml.attribute(child, "id"), text.length());
                case "commentRangeEnd" -> commentEnd(xml.attribute(child, "id"));
                default -> {}
            }
        }
    }

    private String hyperlink(Element link) {
        String id = link.getAttributeNS(WordXml.RELATIONSHIPS_NAMESPACE, "id");
        if (!id.isEmpty()) return parts.hyperlinkTarget(id);
        String anchor = xml.attribute(link, "anchor");
        return anchor.isEmpty() ? "" : "#" + anchor;
    }

    private void wrap(Element wrapper, State state, @Nullable MarkKind kind, String reference) {
        island++;
        int from = text.length();
        walk(wrapper, state);
        island++;
        if (kind != null) {
            String handle = WordIdentityData.handle(wrapper);
            marks.add(new Mark(kind, from, text.length(), handle == null ? reference : handle));
        }
    }

    private void control(Element control, State state) {
        Element content = xml.child(control, "sdtContent");
        if (content == null) return;
        island++;
        int from = text.length();
        walk(content, new State(state.inserted(), state.deleted(), true));
        island++;
        marks.add(new Mark(MarkKind.CONTROL, from, text.length(), ""));
    }

    private void commentEnd(String id) {
        Integer from = openComments.remove(id);
        if (from == null) return;
        endedComments.add(id);
        marks.add(new Mark(MarkKind.COMMENT, from, text.length(), commentHandles.getOrDefault(id, id)));
    }

    private void run(Element run, State state) {
        Element properties = xml.child(run, "rPr");
        String characterStyle = xml.value(properties == null ? null : xml.child(properties, "rStyle"));
        boolean hidden = xml.toggle(parts.styles().runProperty(properties, characterStyle, paragraphStyle, "vanish"));
        int start = text.length();
        for (Node node = run.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element child)) continue;
            boolean inField = !fields.isEmpty();
            boolean instruction = fields.contains(Field.INSTRUCTION);
            boolean result = inField && !instruction;
            boolean locked = state.locked() || result;
            switch (xml.name(child)) {
                case "t" -> {
                    if (!instruction) piece(child, run, Kind.TEXT, child.getTextContent(), state, hidden, locked);
                }
                case "delText" -> {
                    if (!instruction) {
                        piece(child, run, Kind.TEXT, child.getTextContent(), withDeleted(state), hidden, locked);
                    }
                }
                case "tab", "ptab" -> {
                    if (!instruction) piece(child, run, Kind.TAB, "\t", state, hidden, locked);
                }
                case "cr" -> {
                    if (!instruction) piece(child, run, Kind.BREAK, "\n", state, hidden, locked);
                }
                case "br" -> {
                    String type = xml.attribute(child, "type");
                    if (type.isEmpty() || type.equals("textWrapping")) {
                        if (!instruction) piece(child, run, Kind.BREAK, "\n", state, hidden, locked);
                    } else if (type.equals("page")) {
                        marks.add(new Mark(MarkKind.PAGE_BREAK, text.length(), text.length(), ""));
                    } else {
                        marks.add(new Mark(MarkKind.COLUMN_BREAK, text.length(), text.length(), ""));
                    }
                }
                case "fldChar" -> boundary(xml.attribute(child, "fldCharType"));
                case "drawing", "pict", "object" -> drawing(child);
                case "footnoteReference" ->
                    marks.add(new Mark(MarkKind.FOOTNOTE, text.length(), text.length(), xml.attribute(child, "id")));
                case "endnoteReference" ->
                    marks.add(new Mark(MarkKind.ENDNOTE, text.length(), text.length(), xml.attribute(child, "id")));
                case "commentReference" -> {
                    String id = xml.attribute(child, "id");
                    if (!endedComments.contains(id)) {
                        marks.add(new Mark(
                                MarkKind.COMMENT, text.length(), text.length(), commentHandles.getOrDefault(id, id)));
                    }
                }
                default -> {}
            }
        }
        if (text.length() > start) runs.add(new RunSpan(start, text.length(), run));
        if (hidden && text.length() > start) marks.add(new Mark(MarkKind.HIDDEN, start, text.length(), ""));
    }

    private static State withDeleted(State state) {
        return new State(state.inserted(), true, state.locked());
    }

    private void drawing(Element drawing) {
        boolean textBox = !xml.descendants(drawing, "txbxContent").isEmpty();
        marks.add(new Mark(textBox ? MarkKind.TEXT_BOX : MarkKind.DRAWING, text.length(), text.length(), ""));
    }

    private void boundary(String type) {
        island++;
        switch (type) {
            case "begin" -> {
                fields.push(Field.INSTRUCTION);
                fieldStarts.push(text.length());
            }
            case "separate" -> {
                if (!fields.isEmpty()) {
                    fields.pop();
                    fields.push(Field.RESULT);
                    fieldStarts.pop();
                    fieldStarts.push(text.length());
                }
            }
            case "end" -> {
                if (!fields.isEmpty()) {
                    Field ended = fields.pop();
                    int from = fieldStarts.pop();
                    if (ended == Field.RESULT) marks.add(new Mark(MarkKind.FIELD, from, text.length(), ""));
                }
            }
            default -> {}
        }
    }

    private void piece(
            Element source, Element run, Kind kind, String content, State state, boolean hidden, boolean locked) {
        if (content.isEmpty()) return;
        int from = text.length();
        text.append(content);
        pieces.add(new Piece(
                from, text.length(), kind, source, run, state.deleted(), state.inserted(), hidden, locked, island));
    }
}
