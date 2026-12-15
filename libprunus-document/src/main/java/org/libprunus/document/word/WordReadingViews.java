package org.libprunus.document.word;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Position;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.word.WordDocuments.ExportKind;
import org.libprunus.document.word.WordDocuments.Item;
import org.libprunus.document.word.WordDocuments.Lookup;
import org.libprunus.document.word.WordDocuments.Mark;
import org.libprunus.document.word.WordDocuments.Page;
import org.libprunus.document.word.WordDocuments.Presentation;
import org.libprunus.document.word.WordDocuments.Run;
import org.libprunus.document.word.WordDocuments.Selection;
import org.libprunus.document.word.WordDocuments.View;
import org.libprunus.document.word.WordHandles.Handled;
import org.libprunus.document.word.WordNumbering.Counters;
import org.libprunus.document.word.WordParts.Role;
import org.libprunus.document.word.WordText.MarkKind;
import org.libprunus.document.word.WordTraversal.Entry;
import org.libprunus.document.word.WordTraversal.Kind;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

// The items one lookup asks for: the nodes it selects, shown as the presentation it names, and one page of them.
final class WordReadingViews {
    private static final int SNIPPET_CONTEXT = 30;

    record Selected(List<Item> items, Optional<Integer> next) {}

    private record Candidate(Kind kind, @Nullable Element element, String handle, Role role) {}

    private final WordParts live;
    private final WordSnapshot snapshot;
    private final Map<String, String> contents;
    private @Nullable WordExport outlined;
    private @Nullable WordParts outlinedView;

    WordReadingViews(WordParts live, WordSnapshot snapshot) {
        this.live = live;
        this.snapshot = snapshot;
        this.contents = snapshot.contents();
    }

    Selected select(Lookup lookup) throws IOException {
        Page page = lookup.page();
        if (page.offset() < 0 || page.count() <= 0) throw new Rejected(Reason.ADDRESS);
        View view = lookup.view();
        Presentation presentation = view == View.FINAL ? Presentation.FINAL : lookup.presentation();
        if (view == View.SEARCH && lookup.search().isEmpty()) throw new Rejected(Reason.ADDRESS);
        Selection selection = lookup.selection();
        if (selection.handle().isPresent()
                && snapshot.handles().byHandle(selection.handle().get()) == null) {
            throw new Rejected(Reason.ADDRESS);
        }
        if (view == View.DIFF) return new Selected(List.of(), Optional.empty());

        WordParts shown = presentation == Presentation.MARKED ? live : resolved(presentation);
        List<Candidate> candidates = candidates(shown);
        Map<Element, String> labels = labels(shown, candidates);
        var export = new WordExport(shown, view == View.MARKDOWN ? ExportKind.MARKDOWN : ExportKind.TEXT, true, true);
        var chosen = new ArrayList<Item>();
        var counters = new Counters();
        for (Candidate candidate : candidates) {
            Element element = candidate.element();
            String projection = "";
            if (candidate.kind() == Kind.PARAGRAPH && element != null && (view == View.TEXT || view == View.MARKDOWN)) {
                projection = export.projection(element, WordText.of(shown, element, Map.of()), counters);
            }
            if (!included(view, selection, lookup, candidate, shown)) continue;
            Optional<Item> item = item(view, lookup, shown, candidate, labels, projection);
            item.ifPresent(chosen::add);
        }
        int from = Math.min(page.offset(), chosen.size());
        int to = (int) Math.min((long) from + page.count(), chosen.size());
        Optional<Integer> next = to < chosen.size() ? Optional.of(to) : Optional.empty();
        return new Selected(List.copyOf(chosen.subList(from, to)), next);
    }

    private WordParts resolved(Presentation presentation) throws IOException {
        WordParts view = live.detached();
        WordRevisions.resolveAll(view, presentation == Presentation.FINAL);
        return view;
    }

    private List<Candidate> candidates(WordParts shown) throws IOException {
        var candidates = new ArrayList<Candidate>();
        if (shown == live) {
            for (Handled node : snapshot.handles().nodes()) {
                candidates.add(new Candidate(
                        node.entry().kind(),
                        node.entry().element(),
                        node.handle(),
                        node.entry().role()));
            }
            return candidates;
        }
        for (Entry entry : WordTraversal.of(shown, Integer.MAX_VALUE)) {
            Element element = entry.element();
            String handle = element == null ? null : WordIdentityData.handle(element);
            if (handle != null && contents.containsKey(handle)) {
                candidates.add(new Candidate(entry.kind(), element, handle, entry.role()));
            }
        }
        return candidates;
    }

    // Counters run over the whole document before any filter or page, so a label does not depend on what is shown.
    private Map<Element, String> labels(WordParts shown, List<Candidate> candidates) {
        var export = new WordExport(shown, ExportKind.TEXT, false, false);
        var counters = new Counters();
        var labels = new IdentityHashMap<Element, String>();
        for (Candidate candidate : candidates) {
            Element element = candidate.element();
            if (candidate.kind() != Kind.PARAGRAPH || element == null) continue;
            labels.put(element, export.labelOf(element, WordText.paragraphStyle(shown.xml(), element), counters));
        }
        return labels;
    }

    private boolean included(View view, Selection selection, Lookup lookup, Candidate candidate, WordParts shown) {
        Kind kind = candidate.kind();
        Element element = candidate.element();
        if (selection.handle().isPresent())
            return candidate.handle().equals(selection.handle().get());
        boolean named = kind == Kind.SETTINGS || kind == Kind.METADATA || kind == Kind.REVISIONS;
        boolean kindMatches = switch (view) {
            case METADATA -> kind == Kind.METADATA;
            case SETTINGS -> kind == Kind.SETTINGS;
            case COMMENTS -> kind == Kind.COMMENT;
            case REVISIONS -> kind == Kind.REVISION;
            case OUTLINE, SEARCH, TEXT, MARKDOWN -> kind == Kind.PARAGRAPH;
            case BLOCKS, FINAL -> (kind == Kind.PARAGRAPH || kind == Kind.TABLE) && !insideCell(element, shown);
            case ELEMENTS -> !named && kind != Kind.REVISION && kind != Kind.COMMENT;
            case DIFF -> false;
        };
        if (!kindMatches) return false;
        if (named || kind == Kind.COMMENT && view == View.COMMENTS) return true;
        if (!roleMatches(selection.part(), candidate.role())) return false;
        if (selection.owner().isPresent() && !within(element, selection.owner().get())) return false;
        return switch (view) {
            case OUTLINE -> element != null && outlineOf(shown, element).isPresent();
            case SEARCH ->
                element != null
                        && !matches(shown, element, lookup.search().orElse("")).isEmpty();
            default -> true;
        };
    }

    private static boolean roleMatches(WordDocuments.Part part, Role role) {
        return switch (part) {
            case ALL -> true;
            case BODY -> role == Role.MAIN;
            case HEADER -> role == Role.HEADER;
            case FOOTER -> role == Role.FOOTER;
            case FOOTNOTE -> role == Role.FOOTNOTES;
            case ENDNOTE -> role == Role.ENDNOTES;
            case COMMENT -> role == Role.COMMENTS;
        };
    }

    private boolean insideCell(@Nullable Element element, WordParts shown) {
        if (element == null) return false;
        for (Node node = element.getParentNode(); node != null; node = node.getParentNode()) {
            if (shown.xml().is(node, "tc")) return true;
        }
        return false;
    }

    private boolean within(@Nullable Element element, String owner) {
        if (element == null) return false;
        for (Node node = element.getParentNode(); node != null; node = node.getParentNode()) {
            if (owner.equals(WordIdentityData.handle(node))) return true;
        }
        return false;
    }

    private OptionalInt outlineOf(WordParts shown, Element paragraph) {
        WordExport export = outlined;
        if (export == null || outlinedView != shown) {
            export = new WordExport(shown, ExportKind.TEXT, false, false);
            outlined = export;
            outlinedView = shown;
        }
        return export.outline(paragraph, WordText.paragraphStyle(shown.xml(), paragraph));
    }

    private List<int[]> matches(WordParts shown, Element paragraph, String search) {
        String text = WordText.of(shown, paragraph, Map.of()).text();
        var found = new ArrayList<int[]>();
        if (search.isEmpty()) return found;
        for (int at = 0; at + search.length() <= text.length(); at++) {
            if (text.regionMatches(true, at, search, 0, search.length())) {
                found.add(new int[] {at, at + search.length()});
                at += search.length() - 1;
            }
        }
        return found;
    }

    private Optional<Item> item(
            View view,
            Lookup lookup,
            WordParts shown,
            Candidate candidate,
            Map<Element, String> labels,
            String projection)
            throws IOException {
        Element element = candidate.element();
        String handle = candidate.handle();
        String expected = contents.get(handle);
        if (expected == null) return Optional.empty();
        var anchor = new Position(handle, expected);
        WordXml xml = shown.xml();
        var attributes = new LinkedHashMap<String, String>();
        Optional<String> markup = Optional.empty();
        if (element != null && lookup.detail() == WordDocuments.Detail.XML)
            markup = Optional.of(shown.fragment(element));
        switch (candidate.kind()) {
            case PARAGRAPH -> {
                if (element == null) return Optional.empty();
                return Optional.of(
                        paragraph(view, lookup, shown, element, anchor, labels, projection, markup, attributes));
            }
            case TABLE -> {
                if (element == null) return Optional.empty();
                attributes.put(
                        "rows", Integer.toString(xml.children(element, "tr").size()));
                attributes.put("columns", Integer.toString(snapshot.columns(element)));
                return Optional.of(plain(anchor, "table", "", markup, attributes));
            }
            case ROW -> {
                if (element == null) return Optional.empty();
                var cells = new ArrayList<String>();
                for (Element cell : xml.children(element, "tc")) cells.add(snapshot.cellText(cell));
                return Optional.of(plain(anchor, "row", String.join("\t", cells), markup, attributes));
            }
            case CELL -> {
                if (element == null) return Optional.empty();
                Element properties = xml.child(element, "tcPr");
                Element span = properties == null ? null : xml.child(properties, "gridSpan");
                if (span != null) attributes.put("span", xml.attribute(span, "val"));
                Element merge = properties == null ? null : xml.child(properties, "vMerge");
                if (merge != null) attributes.put("merge", xml.attribute(merge, "val"));
                return Optional.of(plain(anchor, "cell", snapshot.cellText(element), markup, attributes));
            }
            case STORY -> {
                String name = element == null ? null : shown.nameOf(element);
                attributes.put("part", name == null ? "" : name);
                attributes.put("blocks", element == null ? "0" : Integer.toString(snapshot.blocks(element)));
                return Optional.of(plain(anchor, "story", "", markup, attributes));
            }
            case REVISION -> {
                if (element == null) return Optional.empty();
                attributes.put("type", xml.name(element));
                attributes.put("id", xml.attribute(element, "id"));
                attributes.put("author", xml.attribute(element, "author"));
                attributes.put("date", xml.attribute(element, "date"));
                return Optional.of(plain(anchor, "revision", revisionText(xml, element), markup, attributes));
            }
            case COMMENT -> {
                if (element == null) return Optional.empty();
                attributes.put("author", xml.attribute(element, "author"));
                attributes.put("initials", xml.attribute(element, "initials"));
                attributes.put("date", xml.attribute(element, "date"));
                attributes.put("anchor", snapshot.anchorOfComment(handle));
                return Optional.of(plain(anchor, "comment", snapshot.commentText(element), markup, attributes));
            }
            case SETTINGS -> {
                attributes.putAll(WordProperties.settings(live));
                return Optional.of(plain(anchor, "settings", "", markup, attributes));
            }
            case METADATA -> {
                attributes.putAll(WordProperties.metadata(live));
                return Optional.of(plain(anchor, "metadata", "", markup, attributes));
            }
            case REVISIONS -> {
                int count = 0;
                for (Handled node : snapshot.handles().nodes()) {
                    if (node.entry().kind() == Kind.REVISION) count++;
                }
                attributes.put("count", Integer.toString(count));
                return Optional.of(plain(anchor, "revisions", "", markup, attributes));
            }
        }
        throw new IllegalStateException(candidate.kind().name());
    }

    private static Item plain(
            Position anchor, String kind, String text, Optional<String> markup, Map<String, String> attributes) {
        return new Item(
                anchor,
                kind,
                text,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                List.of(),
                List.of(),
                markup,
                attributes);
    }

    private static String revisionText(WordXml xml, Element revision) {
        var text = new StringBuilder();
        for (String name : List.of("t", "delText")) {
            for (Element piece : xml.descendants(revision, name)) text.append(piece.getTextContent());
        }
        return text.toString();
    }

    private Item paragraph(
            View view,
            Lookup lookup,
            WordParts shown,
            Element element,
            Position anchor,
            Map<Element, String> labels,
            String projection,
            Optional<String> markup,
            Map<String, String> attributes) {
        WordXml xml = shown.xml();
        WordText.Model model = WordText.of(shown, element, Map.of());
        String styleId = WordText.paragraphStyle(xml, element);
        OptionalInt level = outlineOf(shown, element);
        String label = labels.getOrDefault(element, "");
        var marks = new ArrayList<Mark>();
        for (WordText.Mark mark : model.marks()) marks.add(convert(mark));
        if (model.markInserted()) attributes.put("paragraph_mark", "inserted");
        if (model.markDeleted()) attributes.put("paragraph_mark", "deleted");
        String text = model.text();
        if (view == View.TEXT || view == View.MARKDOWN) text = projection;
        if (view == View.SEARCH) {
            for (int[] found : matches(shown, element, lookup.search().orElse(""))) {
                int from = Math.max(0, found[0] - SNIPPET_CONTEXT);
                int to = Math.min(model.text().length(), found[1] + SNIPPET_CONTEXT);
                marks.add(new Mark(
                        MarkKind.MATCH.spelling(),
                        found[0],
                        found[1],
                        Optional.of(model.text().substring(from, to))));
            }
        }
        var runs = new ArrayList<Run>();
        if (lookup.detail() != WordDocuments.Detail.SUMMARY) {
            for (WordText.RunSpan span : model.runs()) runs.add(run(shown, span, model, styleId));
        }
        boolean heading = view == View.OUTLINE && level.isPresent();
        return new Item(
                anchor,
                heading ? "heading" : "paragraph",
                text,
                styleId.isEmpty() ? Optional.empty() : Optional.of(styleId),
                level.isPresent() ? Optional.of(level.getAsInt() + 1) : Optional.empty(),
                label.isEmpty() ? Optional.empty() : Optional.of(label),
                marks,
                runs,
                markup,
                attributes);
    }

    private static Mark convert(WordText.Mark mark) {
        return new Mark(
                mark.kind().spelling(),
                mark.from(),
                mark.to(),
                mark.reference().isEmpty() ? Optional.empty() : Optional.of(mark.reference()));
    }

    private Run run(WordParts shown, WordText.RunSpan span, WordText.Model model, String paragraphStyle) {
        WordXml xml = shown.xml();
        Element properties = xml.child(span.run(), "rPr");
        String characterStyle = xml.value(properties == null ? null : xml.child(properties, "rStyle"));
        var values = new LinkedHashMap<String, String>();
        if (!characterStyle.isEmpty()) values.put("style", characterStyle);
        if (xml.toggle(shown.styles().runProperty(properties, characterStyle, paragraphStyle, "b"))) {
            values.put("bold", "true");
        }
        if (xml.toggle(shown.styles().runProperty(properties, characterStyle, paragraphStyle, "i"))) {
            values.put("italic", "true");
        }
        if (properties != null) {
            direct(xml, properties, "u", "underline", values);
            direct(xml, properties, "sz", "size", values);
            Element fonts = xml.child(properties, "rFonts");
            if (fonts != null && !xml.attribute(fonts, "ascii").isEmpty())
                values.put("font", xml.attribute(fonts, "ascii"));
        }
        var marks = new ArrayList<Mark>();
        for (WordText.Mark mark : model.marks()) {
            if (mark.from() < span.to() && mark.to() > span.from()
                    || mark.from() == mark.to() && mark.from() >= span.from() && mark.from() < span.to()) {
                marks.add(convert(mark));
            }
        }
        return new Run(span.from(), span.to(), model.text().substring(span.from(), span.to()), values, marks);
    }

    private static void direct(WordXml xml, Element properties, String name, String key, Map<String, String> values) {
        Element found = xml.child(properties, name);
        if (found != null && !xml.attribute(found, "val").isEmpty()) values.put(key, xml.attribute(found, "val"));
    }
}
