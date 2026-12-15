package org.libprunus.document.word;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Position;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.word.WordDocuments.Command;
import org.libprunus.document.word.WordDocuments.Comment;
import org.libprunus.document.word.WordDocuments.Delete;
import org.libprunus.document.word.WordDocuments.Grid;
import org.libprunus.document.word.WordDocuments.Insert;
import org.libprunus.document.word.WordDocuments.Metadata;
import org.libprunus.document.word.WordDocuments.Paragraph;
import org.libprunus.document.word.WordDocuments.Replace;
import org.libprunus.document.word.WordDocuments.Resolution;
import org.libprunus.document.word.WordDocuments.Resolve;
import org.libprunus.document.word.WordDocuments.Rewrite;
import org.libprunus.document.word.WordDocuments.Scope;
import org.libprunus.document.word.WordDocuments.SetCell;
import org.libprunus.document.word.WordDocuments.SetStyle;
import org.libprunus.document.word.WordDocuments.Side;
import org.libprunus.document.word.WordDocuments.Track;
import org.libprunus.document.word.WordHandles.Handled;
import org.libprunus.document.word.WordParts.Role;
import org.libprunus.document.word.WordTraversal.Kind;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

// One command applied to the working tree: the target it names, the permission it needs, and the edit it makes.
final class WordMutation {
    private static final String WORD_CONTENT = "application/vnd.openxmlformats-officedocument.wordprocessingml.";
    private static final String RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";

    enum Capability {
        TEXT,
        COMMENT,
        SETTINGS,
        RESOLVE
    }

    record Planned(Element paragraph, String text) {}

    record Result(List<String> synchronizedRanges, List<String> unsynchronizedRanges) {}

    private final WordParts parts;
    private final WordXml xml;
    private final WordHandles handles;
    private final boolean tracked;
    private final WordRevisions revisions;
    private final WordTextEdits edits;
    private final List<Planned> planned = new ArrayList<>();
    private @Nullable Set<Element> permitted;

    WordMutation(WordParts parts, WordHandles handles, Map<String, String> commentHandles, boolean tracked) {
        this.parts = parts;
        this.xml = parts.xml();
        this.handles = handles;
        this.tracked = tracked;
        this.revisions = new WordRevisions(parts);
        this.edits = new WordTextEdits(parts, revisions, commentHandles);
    }

    List<Planned> planned() {
        return List.copyOf(planned);
    }

    Result apply(Command command, List<Position> positions) throws IOException {
        List<Handled> targets = new ArrayList<>();
        for (Position position : positions) {
            Handled node = handles.byHandle(position.handle());
            if (node == null) throw new Rejected(Reason.ADDRESS);
            targets.add(node);
        }
        return switch (command) {
            case Insert insert -> insert(first(targets), insert);
            case Replace replace -> replace(targets, replace);
            case Rewrite rewrite -> rewrite(first(targets), rewrite.text());
            case Delete ignored -> delete(targets);
            case SetStyle style -> style(targets, style.style());
            case SetCell cell -> cell(first(targets), cell.text());
            case Grid grid -> grid(first(targets), grid);
            case Comment comment -> comment(targets, comment);
            case Track track -> track(track.enabled());
            case Resolve resolve -> resolve(targets, resolve);
            case Metadata metadata -> metadata(metadata.fields());
        };
    }

    private static Handled first(List<Handled> targets) throws Rejected {
        if (targets.isEmpty()) throw new Rejected(Reason.ADDRESS);
        return targets.getFirst();
    }

    // Everything outside the main body has no target in the edit schema.
    private Element editable(Handled node, Kind... kinds) throws Rejected {
        Element element = node.entry().element();
        boolean allowed = false;
        for (Kind kind : kinds) allowed |= node.entry().kind() == kind;
        if (!allowed || element == null || !node.entry().part().equals(parts.mainName())) {
            throw new Rejected(Reason.ADDRESS);
        }
        return element;
    }

    private List<Element> paragraphs(List<Handled> targets) throws Rejected {
        var paragraphs = new ArrayList<Element>();
        for (Handled node : targets) {
            Element paragraph = editable(node, Kind.PARAGRAPH);
            permit(Capability.TEXT, paragraph);
            paragraphs.add(paragraph);
        }
        if (paragraphs.isEmpty()) throw new Rejected(Reason.ADDRESS);
        return paragraphs;
    }

    private void permit(Capability capability, @Nullable Element paragraph) throws Rejected {
        WordProperties.Protection protection = WordProperties.protection(parts);
        if (!protection.enforced()) return;
        boolean allowed = switch (protection.mode()) {
            case "readOnly" -> paragraph != null && inPermission(paragraph);
            case "comments" -> capability == Capability.COMMENT;
            case "trackedChanges" -> capability == Capability.TEXT && tracked;
            default -> false;
        };
        if (!allowed) throw new Rejected(Reason.PROTECTED);
    }

    private boolean inPermission(Element paragraph) throws Rejected {
        Set<Element> allowed = permitted;
        if (allowed == null) {
            allowed = Collections.newSetFromMap(new IdentityHashMap<>());
            Set<String> open = new HashSet<>();
            var everything = parts.body().getElementsByTagNameNS("*", "*");
            for (int index = 0; index < everything.getLength(); index++) {
                Element element = (Element) everything.item(index);
                String name = xml.name(element);
                if (name.equals("permStart")) {
                    open.add(xml.attribute(element, "id"));
                    Element owner = revisions.paragraphOf(element);
                    if (owner != null) allowed.add(owner);
                } else if (name.equals("permEnd")) {
                    open.remove(xml.attribute(element, "id"));
                } else if (name.equals("p") && !open.isEmpty()) {
                    allowed.add(element);
                }
            }
            permitted = allowed;
        }
        return allowed.contains(paragraph);
    }

    private String styleId(String requested) throws Rejected {
        String id = parts.styles().paragraphStyleId(requested);
        if (id == null) {
            throw new Rejected(
                    new Refusal(Reason.STYLE, Optional.empty(), parts.styles().paragraphCandidates()));
        }
        return id;
    }

    private Element newParagraph(Element context, String styleId, String text) {
        Element paragraph = edits.created(xml.create(context, "p"));
        if (!styleId.isEmpty()) {
            Element properties = xml.create(paragraph, "pPr");
            properties.appendChild(xml.create(properties, "pStyle", styleId));
            paragraph.appendChild(properties);
        }
        if (tracked) revisions.markParagraph(paragraph, "ins");
        if (!text.isEmpty()) {
            Element run = edits.run(paragraph, null, text);
            if (tracked) {
                Element insertion = edits.created(revisions.insertion(paragraph));
                insertion.appendChild(run);
                paragraph.appendChild(insertion);
            } else {
                paragraph.appendChild(run);
            }
        }
        return paragraph;
    }

    private Result insert(Handled target, Insert insert) throws IOException {
        if (insert.paragraphs().isEmpty()) throw new Rejected(Reason.ADDRESS);
        Element anchor = editable(target, Kind.PARAGRAPH, Kind.TABLE, Kind.STORY, Kind.CELL);
        permit(Capability.TEXT, anchor);
        boolean block =
                target.entry().kind() == Kind.PARAGRAPH || target.entry().kind() == Kind.TABLE;
        if (block == (insert.side() == Side.INSIDE_END)) throw new Rejected(Reason.ADDRESS);
        WordTextEdits.Point place = switch (insert.side()) {
            case BEFORE -> new WordTextEdits.Point(anchor.getParentNode(), anchor);
            case AFTER -> new WordTextEdits.Point(anchor.getParentNode(), anchor.getNextSibling());
            case INSIDE_END ->
                new WordTextEdits.Point(
                        anchor, target.entry().kind() == Kind.STORY ? xml.child(anchor, "sectPr") : null);
        };
        Node parent = place.parent();
        Node before = place.before();
        var created = new ArrayList<Element>();
        var expected = new ArrayList<String>();
        for (Paragraph item : insert.paragraphs()) {
            String id = item.style().isPresent() ? styleId(item.style().get()) : "";
            String text = WordTextEdits.normalize(item.text());
            created.add(newParagraph(anchor, id, text));
            expected.add(text);
        }
        for (Element paragraph : created) parent.insertBefore(paragraph, before);
        if (xml.is(parent, "tc")) trailingParagraph((Element) parent);
        for (int index = 0; index < created.size(); index++) {
            planned.add(new Planned(created.get(index), expected.get(index)));
        }
        return new Result(List.of(), List.of());
    }

    private void trailingParagraph(Element cell) {
        List<Element> children = WordXml.elements(cell);
        if (children.isEmpty() || !xml.is(children.getLast(), "p")) {
            cell.appendChild(edits.created(xml.create(cell, "p")));
        }
    }

    private Result replace(List<Handled> targets, Replace replace) throws IOException {
        String insertion = WordTextEdits.normalize(replace.text());
        List<Element> paragraphs = paragraphs(targets);
        int last = paragraphs.size() - 1;
        for (int index = 0; index <= last; index++) {
            Element paragraph = paragraphs.get(index);
            int length = edits.read(paragraph).text().length();
            int from = index == 0 ? replace.span().from() : 0;
            int to = index == last ? replace.span().to() : length;
            String expected = edits.edit(paragraph, from, to, index == 0 ? insertion : "", tracked, false);
            planned.add(new Planned(paragraph, expected));
        }
        return new Result(List.of(), List.of());
    }

    private Result rewrite(Handled target, String text) throws IOException {
        Element paragraph = editable(target, Kind.PARAGRAPH);
        permit(Capability.TEXT, paragraph);
        int length = edits.read(paragraph).text().length();
        String expected = edits.edit(paragraph, 0, length, WordTextEdits.normalize(text), tracked, true);
        planned.add(new Planned(paragraph, expected));
        return new Result(List.of(), List.of());
    }

    private Result delete(List<Handled> targets) throws IOException {
        for (Element paragraph : paragraphs(targets).reversed()) {
            if (tracked) {
                deleteTracked(paragraph);
            } else {
                remove(paragraph);
            }
        }
        return new Result(List.of(), List.of());
    }

    private void deleteTracked(Element paragraph) {
        revisions.markParagraph(paragraph, "del");
        for (Element run : xml.descendants(paragraph, "r")) {
            if (!within(run, "del")) revisions.delete(run);
        }
    }

    private boolean within(Element node, String wrapper) {
        for (Node current = node.getParentNode(); current != null; current = current.getParentNode()) {
            if (xml.is(current, wrapper)) return true;
            if (xml.is(current, "p")) return false;
        }
        return false;
    }

    // A paragraph that carries a section break, or is the last block a container must keep, is emptied instead.
    private void remove(Element paragraph) {
        Element parent = (Element) paragraph.getParentNode();
        Element properties = xml.child(paragraph, "pPr");
        boolean section = properties != null && xml.child(properties, "sectPr") != null;
        boolean required;
        if (xml.is(parent, "tc")) {
            List<Element> siblings = WordXml.elements(parent);
            int position = siblings.indexOf(paragraph);
            boolean afterParagraph = position > 0 && xml.is(siblings.get(position - 1), "p");
            required = position == siblings.size() - 1 && !afterParagraph;
        } else {
            int blocks = 0;
            for (Element child : WordXml.elements(parent)) {
                if (xml.is(child, "p") || xml.is(child, "tbl")) blocks++;
            }
            required = blocks <= 1;
        }
        if (section || required) {
            for (Element child : WordXml.elements(paragraph)) {
                if (!xml.is(child, "pPr")) paragraph.removeChild(child);
            }
        } else {
            parent.removeChild(paragraph);
        }
    }

    private Result style(List<Handled> targets, String requested) throws IOException {
        String id = styleId(requested);
        for (Element paragraph : paragraphs(targets)) {
            Element properties = xml.property(paragraph, "pPr");
            if (tracked && xml.child(properties, "pPrChange") == null) recordProperties(properties);
            xml.set(xml.property(properties, "pStyle"), "val", id);
        }
        return new Result(List.of(), List.of());
    }

    // The previous direct properties travel with the change, so rejecting it restores them.
    private void recordProperties(Element properties) {
        Element change = revisions.change(properties, "pPrChange");
        Element previous = xml.create(properties, "pPr");
        for (Element child : WordXml.elements(properties)) {
            String name = xml.name(child);
            if (!name.equals("rPr") && !name.equals("sectPr") && !name.equals("pPrChange")) {
                previous.appendChild(child.cloneNode(true));
            }
        }
        change.appendChild(previous);
        properties.appendChild(change);
    }

    private Element cellOf(Handled target) throws Rejected {
        Element element = editable(target, Kind.CELL, Kind.PARAGRAPH, Kind.ROW, Kind.TABLE);
        Element cell = null;
        switch (target.entry().kind()) {
            case CELL -> cell = element;
            case ROW -> cell = xml.child(element, "tc");
            case TABLE -> {
                Element row = xml.child(element, "tr");
                cell = row == null ? null : xml.child(row, "tc");
            }
            case PARAGRAPH -> {
                Node current = element.getParentNode();
                while (current != null && !xml.is(current, "tc")) current = current.getParentNode();
                cell = current instanceof Element found ? found : null;
            }
            case STORY, REVISION, COMMENT, SETTINGS, METADATA, REVISIONS -> {}
        }
        if (cell == null) throw new Rejected(Reason.ADDRESS);
        return cell;
    }

    private Result cell(Handled target, String text) throws IOException {
        Element cell = cellOf(target);
        String insertion = WordTextEdits.normalize(text);
        List<Element> paragraphs = xml.children(cell, "p");
        permit(Capability.TEXT, paragraphs.isEmpty() ? null : paragraphs.getFirst());
        if (paragraphs.isEmpty()) {
            Element created = edits.created(xml.create(cell, "p"));
            cell.appendChild(created);
            paragraphs = List.of(created);
        }
        Element head = paragraphs.getFirst();
        int length = edits.read(head).text().length();
        planned.add(new Planned(head, edits.edit(head, 0, length, insertion, tracked, true)));
        for (Element extra : paragraphs.subList(1, paragraphs.size())) {
            if (tracked) {
                deleteTracked(extra);
            } else {
                cell.removeChild(extra);
            }
        }
        trailingParagraph(cell);
        return new Result(List.of(), List.of());
    }

    private Result grid(Handled target, Grid grid) throws IOException {
        Element cell = cellOf(target);
        permit(Capability.TEXT, null);
        Element table = (Element) cell.getParentNode().getParentNode();
        var planner = new WordTableGrid(xml, table);
        WordTableGrid.Outcome outcome = planner.apply(
                grid.action(), cell, grid.rows(), grid.columns(), grid.side(), tracked ? revisions : null);
        return new Result(outcome.synchronizedRanges(), outcome.unsynchronizedRanges());
    }

    private Result comment(List<Handled> targets, Comment comment) throws IOException {
        List<Element> paragraphs = new ArrayList<>();
        for (Handled node : targets) {
            Element paragraph = editable(node, Kind.PARAGRAPH);
            permit(Capability.COMMENT, paragraph);
            paragraphs.add(paragraph);
        }
        if (paragraphs.isEmpty()) throw new Rejected(Reason.ADDRESS);
        Element head = paragraphs.getFirst();
        Element tail = paragraphs.getLast();
        int from = comment.span().from();
        int to = comment.span().to();
        boolean single = head == tail;
        if (from < 0
                || to < 0
                || from > edits.read(head).text().length()
                || to > edits.read(tail).text().length()
                || single && to < from) {
            throw new Rejected(Reason.ADDRESS);
        }
        String text = WordTextEdits.normalize(comment.text());
        Element root = parts.ensure(
                Role.COMMENTS,
                parts.directory() + "comments.xml",
                xml.namespace(),
                "w:comments",
                WORD_CONTENT + "comments+xml",
                RELATIONSHIP + "comments");
        String id = revisions.identifier();
        Element created = edits.created(xml.create(root, "comment"));
        xml.set(created, "id", id);
        xml.set(created, "author", comment.author().orElse(""));
        Element body = xml.create(created, "p");
        if (!text.isEmpty()) body.appendChild(edits.run(body, null, text));
        created.appendChild(body);
        root.appendChild(created);
        Element rangeStart = xml.create(head, "commentRangeStart");
        xml.set(rangeStart, "id", id);
        WordTextEdits.Point start = edits.point(head, from);
        start.parent().insertBefore(rangeStart, start.before());
        Element rangeEnd = xml.create(tail, "commentRangeEnd");
        xml.set(rangeEnd, "id", id);
        Element reference = xml.create(tail, "r");
        Element mark = xml.create(reference, "commentReference");
        xml.set(mark, "id", id);
        reference.appendChild(mark);
        WordTextEdits.Point end = edits.point(tail, to);
        end.parent().insertBefore(rangeEnd, end.before());
        end.parent().insertBefore(reference, end.before());
        return new Result(List.of("comments"), List.of());
    }

    private Result track(boolean enabled) throws IOException {
        permit(Capability.SETTINGS, null);
        WordProperties.setTracking(parts, enabled);
        return new Result(List.of(), List.of());
    }

    private Result metadata(Map<String, String> fields) throws IOException {
        permit(Capability.SETTINGS, null);
        WordProperties.updateMetadata(parts, fields);
        return new Result(List.of(), List.of());
    }

    private Result resolve(List<Handled> targets, Resolve resolve) throws IOException {
        permit(Capability.RESOLVE, null);
        Set<String> listed = new HashSet<>();
        boolean all = resolve.scope() == Scope.ALL;
        for (Handled node : targets) {
            Kind kind = node.entry().kind();
            if (kind == Kind.REVISIONS) all = true;
            if (kind != Kind.REVISION && kind != Kind.REVISIONS) throw new Rejected(Reason.ADDRESS);
            listed.add(node.handle());
        }
        var inOrder = new ArrayList<Element>();
        for (Handled node : handles.nodes()) {
            Element element = node.entry().element();
            if (node.entry().kind() != Kind.REVISION || element == null) continue;
            if (all || listed.contains(node.handle())) inOrder.add(element);
        }
        if (inOrder.isEmpty()) throw new Rejected(Reason.ADDRESS);
        revisions.resolve(new ArrayList<>(inOrder.reversed()), resolve.resolution() == Resolution.ACCEPT);
        return new Result(List.of(), List.of());
    }
}
