package org.libprunus.document.word;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.word.WordText.Kind;
import org.libprunus.document.word.WordText.Piece;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

// Splices text into and out of the runs of one paragraph without disturbing the formatting around it.
final class WordTextEdits {
    record Point(Node parent, @Nullable Node before) {}

    private final WordParts parts;
    private final WordXml xml;
    private final WordRevisions revisions;
    private final Map<String, String> commentHandles;
    private int sequence;

    WordTextEdits(WordParts parts, WordRevisions revisions, Map<String, String> commentHandles) {
        this.parts = parts;
        this.xml = parts.xml();
        this.revisions = revisions;
        this.commentHandles = commentHandles;
    }

    WordText.Model read(Element paragraph) {
        return WordText.of(parts, paragraph, commentHandles);
    }

    <T extends Node> T created(T node) {
        WordIdentityData.created(node, ++sequence);
        return node;
    }

    // XML 1.0 cannot carry every code point; line ends are normalized to the break the document stores.
    static String normalize(String value) throws Rejected {
        var text = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); ) {
            int point = value.codePointAt(index);
            index += Character.charCount(point);
            boolean valid = point == 0x9
                    || point == 0xA
                    || point == 0xD
                    || point >= 0x20 && point <= 0xD7FF
                    || point >= 0xE000 && point <= 0xFFFD
                    || point >= 0x10000 && point <= 0x10FFFF;
            if (!valid) throw new Rejected(Reason.FORMAT);
            if (point == 0xD) {
                if (index < value.length() && value.charAt(index) == '\n') index++;
                text.append('\n');
            } else {
                text.appendCodePoint(point);
            }
        }
        return text.toString();
    }

    List<Element> content(Element context, String insertion) {
        var nodes = new ArrayList<Element>();
        var segment = new StringBuilder();
        for (int index = 0; index < insertion.length(); index++) {
            char character = insertion.charAt(index);
            if (character != '\t' && character != '\n') {
                segment.append(character);
                continue;
            }
            if (!segment.isEmpty()) nodes.add(xml.textElement(context, "t", segment.toString()));
            segment.setLength(0);
            nodes.add(xml.create(context, character == '\t' ? "tab" : "br"));
        }
        if (!segment.isEmpty()) nodes.add(xml.textElement(context, "t", segment.toString()));
        return nodes;
    }

    Element run(Element template, @Nullable Element source, String insertion) {
        Element run = source == null ? xml.create(template, "r") : (Element) source.cloneNode(false);
        Element properties = source == null ? null : xml.child(source, "rPr");
        if (properties != null) run.appendChild(properties.cloneNode(true));
        for (Element node : content(template, insertion)) run.appendChild(node);
        return created(run);
    }

    private static boolean splitsPair(String text, int offset) {
        return offset > 0
                && offset < text.length()
                && Character.isHighSurrogate(text.charAt(offset - 1))
                && Character.isLowSurrogate(text.charAt(offset));
    }

    // Returns the text the paragraph must hold afterwards, so a faulty splice is caught by the caller.
    String edit(Element paragraph, int from, int to, String insertion, boolean tracked, boolean skipProtected)
            throws Rejected {
        WordText.Model model = read(paragraph);
        String text = model.text();
        if (from < 0 || to < from || to > text.length() || splitsPair(text, from) || splitsPair(text, to)) {
            throw new Rejected(Reason.ADDRESS);
        }
        var covered = new ArrayList<Piece>();
        for (Piece piece : model.pieces()) {
            if (piece.to() <= from || piece.from() >= to) continue;
            if (!piece.editable()) {
                if (skipProtected) continue;
                throw new Rejected(Reason.PROTECTED);
            }
            covered.add(piece);
        }
        Piece host = covered.isEmpty() ? neighbour(model, from, skipProtected) : covered.getFirst();
        String expected;
        if (tracked) {
            int at = covered.isEmpty() ? from : Math.min(to, covered.getFirst().to());
            expected = text.substring(0, at) + insertion + text.substring(at);
            trackedEdit(paragraph, covered, host, from, to, insertion);
        } else {
            var remaining = new StringBuilder(text);
            for (Piece piece : covered.reversed()) {
                remaining.delete(Math.max(from, piece.from()), Math.min(to, piece.to()));
            }
            remaining.insert(from, insertion);
            expected = remaining.toString();
            untrackedEdit(paragraph, covered, host, from, to, insertion);
        }
        return expected;
    }

    @Nullable
    private static Piece neighbour(WordText.Model model, int offset, boolean skipProtected) throws Rejected {
        Piece previous = null;
        Piece next = null;
        for (Piece piece : model.pieces()) {
            if (piece.from() < offset && offset <= piece.to()) previous = piece;
            if (piece.from() == offset && next == null) next = piece;
        }
        if (previous != null && previous.editable()) return previous;
        if (next != null && next.editable()) return next;
        if (previous == null && next == null || skipProtected) return null;
        throw new Rejected(Reason.PROTECTED);
    }

    private void untrackedEdit(
            Element paragraph, List<Piece> covered, @Nullable Piece host, int from, int to, String insertion) {
        for (Piece piece : covered) {
            if (piece != host)
                trim(piece, Math.max(from, piece.from()) - piece.from(), Math.min(to, piece.to()) - piece.from());
        }
        if (host == null) {
            if (!insertion.isEmpty()) paragraph.appendChild(run(paragraph, null, insertion));
            return;
        }
        Element source = host.source();
        Element hostRun = (Element) source.getParentNode();
        var nodes = new ArrayList<Node>();
        boolean text = host.kind() == Kind.TEXT;
        String value = text ? source.getTextContent() : "";
        int start;
        int end;
        if (covered.isEmpty()) {
            start = from - host.from();
            end = start;
        } else {
            start = Math.max(from, host.from()) - host.from();
            end = Math.min(to, host.to()) - host.from();
        }
        if (text && start > 0) nodes.add(xml.textElement(hostRun, "t", value.substring(0, start)));
        nodes.addAll(content(hostRun, insertion));
        if (text && end < value.length()) nodes.add(xml.textElement(hostRun, "t", value.substring(end)));
        if (!text && covered.isEmpty()) {
            Node before = start == 0 ? source : source.getNextSibling();
            for (Node node : nodes) hostRun.insertBefore(node, before);
            return;
        }
        for (Node node : nodes) hostRun.insertBefore(node, source);
        hostRun.removeChild(source);
        clean(hostRun);
    }

    private void trim(Piece piece, int start, int end) {
        Element source = piece.source();
        Element run = (Element) source.getParentNode();
        if (piece.kind() == Kind.TEXT) {
            String value = source.getTextContent();
            String remaining = value.substring(0, start) + value.substring(end);
            if (!remaining.isEmpty()) {
                source.setTextContent(remaining);
                return;
            }
        }
        run.removeChild(source);
        clean(run);
    }

    private void clean(Element run) {
        for (Element child : WordXml.elements(run)) {
            if (!xml.is(child, "rPr")) return;
        }
        WordXml.remove(run);
    }

    private void trackedEdit(
            Element paragraph, List<Piece> covered, @Nullable Piece host, int from, int to, String insertion) {
        Element template = null;
        Node after = null;
        for (Piece piece : covered) {
            Element run = isolate(
                    piece, Math.max(from, piece.from()) - piece.from(), Math.min(to, piece.to()) - piece.from());
            Element deletion = revisions.delete(run);
            if (template == null) {
                template = run;
                after = deletion;
            }
        }
        Node parent;
        Node before;
        if (after != null) {
            parent = after.getParentNode();
            before = after.getNextSibling();
        } else if (host != null) {
            Point point = pointAt(host, from - host.from());
            parent = point.parent();
            before = point.before();
            template = (Element) host.source().getParentNode();
        } else {
            parent = paragraph;
            before = null;
        }
        if (insertion.isEmpty()) return;
        Element wrapper = created(revisions.insertion(paragraph));
        wrapper.appendChild(run(paragraph, template, insertion));
        parent.insertBefore(wrapper, before);
    }

    // Each content child of a run gets a run of its own, with the same properties, so a range can be wrapped alone.
    Element explode(Element run) {
        List<Element> contents = new ArrayList<>();
        for (Element child : WordXml.elements(run)) {
            if (!xml.is(child, "rPr")) contents.add(child);
        }
        Element previous = run;
        Element properties = xml.child(run, "rPr");
        for (int index = 1; index < contents.size(); index++) {
            Element split = (Element) run.cloneNode(false);
            if (properties != null) split.appendChild(properties.cloneNode(true));
            split.appendChild(contents.get(index));
            run.getParentNode().insertBefore(split, previous.getNextSibling());
            previous = split;
        }
        return run;
    }

    private Element isolate(Piece piece, int start, int end) {
        Element source = piece.source();
        explode((Element) source.getParentNode());
        Element run = (Element) source.getParentNode();
        if (piece.kind() != Kind.TEXT) return run;
        String value = source.getTextContent();
        if (start > 0) {
            Element prefix = run(run, run, value.substring(0, start));
            run.getParentNode().insertBefore(prefix, run);
        }
        if (end < value.length()) {
            Element suffix = run(run, run, value.substring(end));
            run.getParentNode().insertBefore(suffix, run.getNextSibling());
        }
        source.setTextContent(value.substring(start, end));
        source.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
        return run;
    }

    // The place inside a paragraph where a marker or a run may stand at a character offset of one piece.
    Point pointAt(Piece piece, int local) {
        explode((Element) piece.source().getParentNode());
        Element run = (Element) piece.source().getParentNode();
        Node parent = run.getParentNode();
        int length = piece.to() - piece.from();
        if (local <= 0) return new Point(parent, run);
        if (local >= length) return new Point(parent, run.getNextSibling());
        Element source = piece.source();
        String value = source.getTextContent();
        Element right = run(run, run, value.substring(local));
        source.setTextContent(value.substring(0, local));
        source.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
        parent.insertBefore(right, run.getNextSibling());
        return new Point(parent, right);
    }

    // The place at a paragraph offset, found in the paragraph as it stands now.
    Point point(Element paragraph, int offset) {
        WordText.Model model = read(paragraph);
        for (Piece piece : model.pieces()) {
            if (piece.from() < offset && offset < piece.to() || piece.from() == offset) {
                return pointAt(piece, offset - piece.from());
            }
        }
        return new Point(paragraph, null);
    }
}
