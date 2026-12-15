package org.libprunus.document.word;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.OfficeSemanticChanges;
import org.libprunus.document.word.WordHandles.Handled;
import org.libprunus.document.word.WordTraversal.Kind;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

// What each handle stands for: the content a caller anchors to, and the logical image the diff compares.
final class WordSnapshot {
    private static final int EXCERPT_CHARACTERS = 120;

    private final WordParts parts;
    private final WordXml xml;
    private final WordHandles handles;
    private final Map<Element, WordText.Model> models = new IdentityHashMap<>();
    private final Map<String, String> commentHandles = new HashMap<>();
    private final Map<String, String> commentAnchors = new HashMap<>();
    private boolean anchorsRead;

    WordSnapshot(WordParts parts, WordHandles handles) {
        this.parts = parts;
        this.xml = parts.xml();
        this.handles = handles;
        for (Handled node : handles.nodes()) {
            Element element = node.entry().element();
            if (node.entry().kind() == Kind.COMMENT && element != null) {
                commentHandles.put(xml.attribute(element, "id"), node.handle());
            }
        }
    }

    WordHandles handles() {
        return handles;
    }

    WordText.Model model(Element paragraph) {
        WordText.Model model = models.get(paragraph);
        if (model == null) {
            model = WordText.of(parts, paragraph, commentHandles);
            models.put(paragraph, model);
        }
        return model;
    }

    Map<String, String> contents() {
        var contents = new LinkedHashMap<String, String>();
        for (Handled node : handles.nodes()) contents.put(node.handle(), content(node));
        return contents;
    }

    String content(Handled node) {
        Element element = node.entry().element();
        return switch (node.entry().kind()) {
            case STORY -> element == null ? "0" : Integer.toString(blocks(element));
            case PARAGRAPH -> element == null ? "" : model(element).text();
            case TABLE ->
                element == null
                        ? ""
                        : OfficeIdentities.framed(
                                Integer.toString(xml.children(element, "tr").size()),
                                Integer.toString(columns(element)));
            case ROW -> element == null ? "" : rowText(element);
            case CELL -> element == null ? "" : cellText(element);
            case REVISION -> element == null ? "" : revision(element);
            case COMMENT -> element == null ? "" : comment(element);
            case SETTINGS -> framed(WordProperties.settings(parts));
            case METADATA -> framed(WordProperties.metadata(parts));
            case REVISIONS -> revisions();
        };
    }

    private static String framed(Map<String, String> values) {
        var components = new ArrayList<String>();
        for (var entry : values.entrySet()) {
            components.add(entry.getKey());
            components.add(entry.getValue());
        }
        return OfficeIdentities.framed(components.toArray(String[]::new));
    }

    private String revisions() {
        var components = new ArrayList<String>();
        for (Handled node : handles.nodes()) {
            Element element = node.entry().element();
            if (node.entry().kind() == Kind.REVISION && element != null) {
                components.add(node.handle());
                components.add(xml.name(element));
            }
        }
        return OfficeIdentities.framed(components.toArray(String[]::new));
    }

    int blocks(Element container) {
        int count = 0;
        for (Element child : WordXml.elements(container)) {
            if (xml.is(child, "p") || xml.is(child, "tbl")) count++;
        }
        return count;
    }

    int columns(Element table) {
        Element grid = xml.child(table, "tblGrid");
        return grid == null ? 0 : xml.children(grid, "gridCol").size();
    }

    private String rowText(Element row) {
        var cells = new ArrayList<String>();
        for (Element cell : xml.children(row, "tc")) cells.add(cellText(cell));
        return String.join("\t", cells);
    }

    String cellText(Element cell) {
        var texts = new ArrayList<String>();
        for (Element paragraph : xml.children(cell, "p"))
            texts.add(model(paragraph).text());
        return String.join("\n", texts);
    }

    private String revision(Element revision) {
        String excerpt = "";
        if (xml.name(revision).equals("ins")
                || xml.name(revision).equals("del")
                || xml.name(revision).startsWith("move")) {
            var text = new StringBuilder();
            for (String name : List.of("t", "delText")) {
                for (Element piece : xml.descendants(revision, name)) text.append(piece.getTextContent());
            }
            excerpt = text.length() > EXCERPT_CHARACTERS ? text.substring(0, EXCERPT_CHARACTERS) : text.toString();
        }
        return OfficeIdentities.framed(
                xml.name(revision),
                xml.attribute(revision, "id"),
                xml.attribute(revision, "author"),
                xml.attribute(revision, "date"),
                excerpt);
    }

    private String comment(Element comment) {
        var text = new StringBuilder();
        for (Element paragraph : xml.descendants(comment, "p")) {
            if (!text.isEmpty()) text.append('\n');
            text.append(model(paragraph).text());
        }
        return OfficeIdentities.framed(
                xml.attribute(comment, "author"),
                xml.attribute(comment, "initials"),
                xml.attribute(comment, "date"),
                text.toString());
    }

    String commentText(Element comment) {
        var text = new StringBuilder();
        for (Element paragraph : xml.descendants(comment, "p")) {
            if (!text.isEmpty()) text.append('\n');
            text.append(model(paragraph).text());
        }
        return text.toString();
    }

    Map<String, String> commentHandles() {
        return commentHandles;
    }

    String containerOf(Element element) {
        for (Node node = element.getParentNode(); node instanceof Element parent; node = node.getParentNode()) {
            String handle = handles.handleOf(parent);
            if (handle != null) return handle;
        }
        return "";
    }

    String predecessorOf(Element element) {
        for (Node node = element.getPreviousSibling(); node != null; node = node.getPreviousSibling()) {
            if (node instanceof Element sibling) {
                String handle = handles.handleOf(sibling);
                if (handle != null) return handle;
            }
        }
        return "";
    }

    private void readAnchors() {
        if (anchorsRead) return;
        anchorsRead = true;
        for (Handled node : handles.nodes()) {
            Element element = node.entry().element();
            if (node.entry().kind() != Kind.PARAGRAPH || element == null) continue;
            for (WordText.Mark mark : model(element).marks()) {
                if (mark.kind() == WordText.MarkKind.COMMENT)
                    commentAnchors.putIfAbsent(mark.reference(), node.handle());
            }
        }
    }

    String anchorOfComment(String commentHandle) {
        readAnchors();
        return commentAnchors.getOrDefault(commentHandle, "");
    }

    Map<String, String> semantic() {
        var image = new LinkedHashMap<String, String>();
        for (Handled node : handles.nodes()) {
            Map<String, String> attributes = attributes(node);
            for (var attribute : attributes.entrySet()) {
                image.put(OfficeSemanticChanges.key(node.handle(), attribute.getKey()), attribute.getValue());
            }
        }
        return image;
    }

    private Map<String, String> attributes(Handled node) {
        var values = new LinkedHashMap<String, String>();
        Element element = node.entry().element();
        switch (node.entry().kind()) {
            case PARAGRAPH -> {
                if (element == null) break;
                WordText.Model model = model(element);
                values.put("text", model.text());
                values.put("style", WordText.paragraphStyle(xml, element));
                values.put("final", finalText(model));
                if (model.markInserted()) values.put("mark", "inserted");
                if (model.markDeleted()) values.put("mark", "deleted");
                position(element, values);
            }
            case TABLE -> {
                if (element == null) break;
                values.put("rows", Integer.toString(xml.children(element, "tr").size()));
                values.put("columns", Integer.toString(columns(element)));
                position(element, values);
            }
            case ROW -> {
                if (element == null) break;
                values.put("text", rowText(element));
                position(element, values);
            }
            case CELL -> {
                if (element == null) break;
                values.put("text", cellText(element));
                Element properties = xml.child(element, "tcPr");
                values.put("span", properties == null ? "" : xml.value(xml.child(properties, "gridSpan")));
                values.put("merge", properties == null ? "" : xml.attribute(mergeOf(properties), "val"));
                position(element, values);
            }
            case REVISION -> {
                if (element == null) break;
                values.put("type", xml.name(element));
                values.put("author", xml.attribute(element, "author"));
                values.put("date", xml.attribute(element, "date"));
                values.put("enclosing", containerOf(element));
                values.put("text", content(node));
            }
            case COMMENT -> {
                if (element == null) break;
                values.put("text", commentText(element));
                values.put("author", xml.attribute(element, "author"));
                values.put("initials", xml.attribute(element, "initials"));
                values.put("date", xml.attribute(element, "date"));
                values.put("anchor", anchorOfComment(node.handle()));
            }
            case SETTINGS -> WordProperties.settings(parts).forEach((name, value) -> values.put(name, value));
            case METADATA -> WordProperties.metadata(parts).forEach((name, value) -> values.put(name, value));
            case STORY -> {
                if (element != null) values.put("blocks", Integer.toString(blocks(element)));
            }
            case REVISIONS -> values.put("revisions", content(node));
        }
        return values;
    }

    private Element mergeOf(Element properties) {
        Element vertical = xml.child(properties, "vMerge");
        return vertical == null ? properties : vertical;
    }

    private void position(Element element, Map<String, String> values) {
        values.put("container", containerOf(element));
        values.put("predecessor", predecessorOf(element));
    }

    static String finalText(WordText.Model model) {
        var text = new StringBuilder();
        for (WordText.Piece piece : model.pieces()) {
            if (!piece.deleted()) text.append(model.text(), piece.from(), piece.to());
        }
        return text.toString();
    }
}
