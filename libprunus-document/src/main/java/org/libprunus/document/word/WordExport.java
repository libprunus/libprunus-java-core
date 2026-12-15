package org.libprunus.document.word;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import org.libprunus.document.markdown.MarkdownLinkTargets;
import org.libprunus.document.word.WordDocuments.ExportKind;
import org.libprunus.document.word.WordNumbering.Counters;
import org.libprunus.document.word.WordParts.Part;
import org.libprunus.document.word.WordParts.Role;
import org.libprunus.document.word.WordText.Kind;
import org.libprunus.document.word.WordText.Mark;
import org.libprunus.document.word.WordText.MarkKind;
import org.libprunus.document.word.WordText.Piece;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

// The final visible text of a document, as plain lines or as simplified Markdown, with a note of what it could not
// keep.
final class WordExport {
    private static final String MARKDOWN_LITERALS = "\\*_[]`<>&|~";

    record Output(String text, List<String> losses) {}

    private final WordParts view;
    private final WordXml xml;
    private final ExportKind kind;
    private final boolean comments;
    private final boolean footnotes;
    private final Set<String> losses = new LinkedHashSet<>();
    private final List<String> blocks = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private final Set<String> noted = new HashSet<>();

    WordExport(WordParts view, ExportKind kind, boolean comments, boolean footnotes) {
        this.view = view;
        this.xml = view.xml();
        this.kind = kind;
        this.comments = comments;
        this.footnotes = footnotes;
    }

    Output render() throws IOException {
        walk(view.body(), new Counters());
        for (Part part : view.parts()) {
            if (part.role() != Role.HEADER && part.role() != Role.FOOTER) continue;
            Document document = view.document(part.name());
            if (document != null
                    && !document.getDocumentElement().getTextContent().isBlank()) {
                losses.add("header_footer:" + part.name());
            }
        }
        blocks.addAll(notes);
        String separator = kind == ExportKind.MARKDOWN ? "\n\n" : "\n";
        return new Output(String.join(separator, blocks) + "\n", List.copyOf(losses));
    }

    private void walk(Element container, Counters counters) throws IOException {
        for (Element child : WordXml.elements(container)) {
            switch (xml.name(child)) {
                case "p" -> paragraph(child, counters);
                case "tbl" -> table(child);
                case "sdt" -> {
                    Element content = xml.child(child, "sdtContent");
                    if (content != null) walk(content, counters);
                }
                case "sdtContent", "customXml", "smartTag" -> walk(child, counters);
                default -> {}
            }
        }
    }

    private String handle(Element element) {
        String handle = WordIdentityData.handle(element);
        return handle == null ? "" : handle;
    }

    private void paragraph(Element paragraph, Counters counters) {
        WordText.Model model = WordText.of(view, paragraph, Map.of());
        String styleId = WordText.paragraphStyle(xml, paragraph);
        String label = labelOf(paragraph, styleId, counters);
        OptionalInt level = outline(paragraph, styleId);
        lost(model, paragraph, label);
        String text = kind == ExportKind.MARKDOWN ? markdown(model, paragraph) : visible(model);
        String line = line(text, label, level, paragraph, styleId);
        if (line.isEmpty() && kind == ExportKind.MARKDOWN) return;
        blocks.add(line);
    }

    String labelOf(Element paragraph, String styleId, Counters counters) {
        var selection = view.numbering().selection(paragraph, styleId);
        return selection.isEmpty() ? "" : view.numbering().label(selection.get(), counters);
    }

    OptionalInt outline(Element paragraph, String styleId) {
        Element properties = xml.child(paragraph, "pPr");
        Element direct = properties == null ? null : xml.child(properties, "outlineLvl");
        if (direct != null) {
            try {
                return OptionalInt.of(Integer.parseInt(xml.value(direct).trim()));
            } catch (NumberFormatException malformed) {
                return OptionalInt.empty();
            }
        }
        return view.styles().outlineLevel(styleId);
    }

    // The one line a paragraph becomes, for the export and for the read projections of it.
    String projection(Element paragraph, WordText.Model model, Counters counters) {
        String styleId = WordText.paragraphStyle(xml, paragraph);
        String label = labelOf(paragraph, styleId, counters);
        String text = kind == ExportKind.MARKDOWN ? markdown(model, paragraph) : visible(model);
        return line(text, label, outline(paragraph, styleId), paragraph, styleId);
    }

    String line(String text, String label, OptionalInt level, Element paragraph, String styleId) {
        if (kind == ExportKind.TEXT) return label.isEmpty() ? text : label + " " + text;
        if (level.isPresent() && level.getAsInt() < 6) return "#".repeat(level.getAsInt() + 1) + " " + text;
        if (label.isEmpty()) return text;
        var selection = view.numbering().selection(paragraph, styleId);
        String indent = "  ".repeat(selection.isPresent() ? selection.get().level() : 0);
        boolean numbered = label.matches("\\d+[.)]");
        if (!numbered && !label.equals("•")) losses.add("unrendered_numbering:" + handle(paragraph));
        return indent + (numbered ? label.replace(')', '.') : "-") + " " + text;
    }

    // What the plain or Markdown text cannot hold, by category and the paragraph that holds it.
    void lost(WordText.Model model, Element paragraph, String label) {
        String handle = handle(paragraph);
        for (Mark mark : model.marks()) {
            String category = switch (mark.kind()) {
                case DRAWING -> "image";
                case TEXT_BOX -> "text_box";
                case CONTROL -> "content_control";
                case FIELD -> "field";
                case PAGE_BREAK, COLUMN_BREAK -> "page_break";
                case HIDDEN -> "hidden_text";
                case FOOTNOTE, ENDNOTE -> footnotes ? note(mark, mark.kind() == MarkKind.FOOTNOTE) : "footnote";
                case COMMENT -> comments ? note(mark, false) : "comment";
                case INSERTED, DELETED, MOVED_FROM, MOVED_TO, HYPERLINK, BOOKMARK, MATCH -> "";
            };
            if (!category.isEmpty()) losses.add(category + ":" + handle);
        }
        if (label.startsWith("[")) losses.add("unrendered_numbering:" + handle);
    }

    // A noted reference is kept as text at the end, so it is no loss; the empty category says so.
    private String note(Mark mark, boolean footnote) {
        if (!noted.add(mark.kind().spelling() + ":" + mark.reference())) return "";
        String text = footnote ? footnoteText(mark.reference(), Role.FOOTNOTES, "footnote") : commentOrNote(mark);
        if (!text.isEmpty()) notes.add(text);
        return "";
    }

    private String commentOrNote(Mark mark) {
        if (mark.kind() == MarkKind.ENDNOTE) return footnoteText(mark.reference(), Role.ENDNOTES, "endnote");
        for (Part part : view.parts()) {
            if (part.role() != Role.COMMENTS) continue;
            Document document = view.document(part.name());
            if (document == null) continue;
            for (Element comment : xml.children(document.getDocumentElement(), "comment")) {
                if (mark.reference().equals(xml.attribute(comment, "id"))) {
                    String author = xml.attribute(comment, "author");
                    return "Comment" + (author.isEmpty() ? "" : " (" + author + ")") + ": " + storyText(comment);
                }
            }
        }
        return "";
    }

    private String footnoteText(String id, Role role, String label) {
        for (Part part : view.parts()) {
            if (part.role() != role) continue;
            Document document = view.document(part.name());
            if (document == null) continue;
            for (Element item : xml.children(document.getDocumentElement(), label)) {
                if (id.equals(xml.attribute(item, "id"))) {
                    return Character.toUpperCase(label.charAt(0)) + label.substring(1) + " " + id + ": "
                            + storyText(item);
                }
            }
        }
        return "";
    }

    private String storyText(Element story) {
        var texts = new ArrayList<String>();
        for (Element paragraph : xml.descendants(story, "p")) {
            texts.add(visible(WordText.of(view, paragraph, Map.of())));
        }
        return String.join(" ", texts);
    }

    String visible(WordText.Model model) {
        var text = new StringBuilder();
        for (Piece piece : model.pieces()) {
            if (!piece.hidden()) text.append(model.text(), piece.from(), piece.to());
        }
        return text.toString();
    }

    String markdown(WordText.Model model, Element paragraph) {
        String styleId = WordText.paragraphStyle(xml, paragraph);
        var out = new StringBuilder();
        String openKey = "";
        var segment = new StringBuilder();
        String target = "";
        boolean bold = false;
        boolean italic = false;
        for (Piece piece : model.pieces()) {
            if (piece.hidden()) continue;
            Element properties = xml.child(piece.run(), "rPr");
            String characterStyle = xml.value(properties == null ? null : xml.child(properties, "rStyle"));
            boolean pieceBold = xml.toggle(view.styles().runProperty(properties, characterStyle, styleId, "b"));
            boolean pieceItalic = xml.toggle(view.styles().runProperty(properties, characterStyle, styleId, "i"));
            String pieceTarget = linkOf(model, piece);
            String key = pieceBold + ":" + pieceItalic + ":" + pieceTarget;
            if (!key.equals(openKey)) {
                flush(out, segment, bold, italic, target);
                openKey = key;
                bold = pieceBold;
                italic = pieceItalic;
                target = pieceTarget;
            }
            String content = model.text().substring(piece.from(), piece.to());
            segment.append(piece.kind() == Kind.BREAK ? "  \n" : escape(content));
        }
        flush(out, segment, bold, italic, target);
        return out.toString();
    }

    private String linkOf(WordText.Model model, Piece piece) {
        for (Mark mark : model.marks()) {
            if (mark.kind() == MarkKind.HYPERLINK && mark.from() <= piece.from() && piece.to() <= mark.to()) {
                String approved = MarkdownLinkTargets.approved(MarkdownLinkTargets.sanitize(mark.reference()));
                return approved.replace(")", "%29").replace(" ", "%20");
            }
        }
        return "";
    }

    private static void flush(StringBuilder out, StringBuilder segment, boolean bold, boolean italic, String target) {
        if (segment.isEmpty()) return;
        String text = segment.toString();
        segment.setLength(0);
        String stripped = text.strip();
        if (stripped.isEmpty()) {
            out.append(text);
            return;
        }
        int leading = text.indexOf(stripped);
        String wrapped = stripped;
        if (italic) wrapped = "*" + wrapped + "*";
        if (bold) wrapped = "**" + wrapped + "**";
        if (!target.isEmpty()) wrapped = "[" + wrapped + "](" + target + ")";
        out.append(text, 0, leading).append(wrapped).append(text, leading + stripped.length(), text.length());
    }

    private static String escape(String text) {
        var out = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (MARKDOWN_LITERALS.indexOf(character) >= 0) out.append('\\');
            out.append(character);
        }
        return out.toString();
    }

    private void table(Element table) {
        String handle = handle(table);
        var rows = new ArrayList<List<String>>();
        int width = 0;
        for (Element row : xml.children(table, "tr")) {
            var cells = new ArrayList<String>();
            for (Element cell : xml.children(row, "tc")) {
                Element properties = xml.child(cell, "tcPr");
                if (properties != null
                        && (xml.child(properties, "gridSpan") != null || xml.child(properties, "vMerge") != null)) {
                    losses.add("table_merge:" + handle);
                }
                if (!xml.descendants(cell, "tbl").isEmpty()) losses.add("nested_table:" + handle);
                var texts = new ArrayList<String>();
                for (Element paragraph : xml.descendants(cell, "p")) {
                    WordText.Model model = WordText.of(view, paragraph, Map.of());
                    lost(model, paragraph, "");
                    texts.add(kind == ExportKind.MARKDOWN ? markdown(model, paragraph) : visible(model));
                }
                cells.add(String.join(" ", texts).replace('\n', ' ').replace('\t', ' '));
            }
            width = Math.max(width, cells.size());
            rows.add(cells);
        }
        if (rows.isEmpty()) return;
        var lines = new ArrayList<String>();
        for (int index = 0; index < rows.size(); index++) {
            lines.add(kind == ExportKind.MARKDOWN ? pipe(rows.get(index), width) : String.join("\t", rows.get(index)));
            if (index == 0 && kind == ExportKind.MARKDOWN) lines.add(pipe(Collections.nCopies(width, "---"), width));
        }
        blocks.add(String.join("\n", lines));
    }

    private static String pipe(List<String> cells, int width) {
        var row = new StringBuilder("|");
        for (int index = 0; index < width; index++) {
            String cell = index < cells.size() ? cells.get(index) : "";
            row.append(' ').append(cell.replace("|", "\\|")).append(" |");
        }
        return row.toString();
    }
}
