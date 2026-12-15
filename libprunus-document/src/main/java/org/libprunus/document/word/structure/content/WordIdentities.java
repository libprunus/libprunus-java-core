package org.libprunus.document.word.structure.content;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.Set;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.xmlbeans.XmlObject;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

public final class WordIdentities {
    public enum Kind {
        QUOTE("_PrunusQuote"),
        CODE("_PrunusCode"),
        COPY("_PrunusCopy");

        final String prefix;

        Kind(String prefix) {
            this.prefix = prefix;
        }
    }

    public record Range(BigInteger id, String name) {
        public void start(XWPFParagraph paragraph) {
            var bookmark = paragraph.getCTP().addNewBookmarkStart();
            bookmark.setId(id);
            bookmark.setName(name);
        }

        public void end(XWPFParagraph paragraph) {
            paragraph.getCTP().addNewBookmarkEnd().setId(id);
        }
    }

    private final Set<String> names = new HashSet<>();
    private final Set<String> identifiers = new HashSet<>();
    private final Set<String> drawingIds = new HashSet<>();
    private int number;
    private int drawing;

    private @Nullable XWPFDocument source;

    public WordIdentities(XWPFDocument document) {
        source = document;
    }

    private void indexDocument(XWPFDocument document) {
        index(document.getDocument());
        document.getHeaderList().forEach(header -> index(header._getHdrFtr()));
        document.getFooterList().forEach(footer -> index(footer._getHdrFtr()));
        document.getFootnotes().forEach(note -> index(note.getCTFtnEdn()));
        document.getEndnotes().forEach(note -> index(note.getCTFtnEdn()));
        var comments = document.getComments();
        if (comments != null) {
            for (var comment : comments) index(comment.getCtComment());
        }
    }

    private void index(XmlObject xml) {
        Node root = xml.getDomNode();
        Node node = root;
        while (node != null) {
            if (node instanceof Element element && drawingIdentity(element) && element.hasAttribute("id")) {
                drawingIds.add(normalize(element.getAttribute("id")));
            }
            if (WordElement.WORD_NAMESPACE.equals(node.getNamespaceURI())
                    && ("bookmarkStart".equals(node.getLocalName()) || "bookmarkEnd".equals(node.getLocalName()))) {
                var attributes = node.getAttributes();
                Node id = attributes.getNamedItemNS(WordElement.WORD_NAMESPACE, "id");
                if (id != null) identifiers.add(normalize(id.getNodeValue()));
                Node name = attributes.getNamedItemNS(WordElement.WORD_NAMESPACE, "name");
                if (name != null) names.add(name.getNodeValue().toLowerCase(java.util.Locale.ROOT));
            }
            if (node.hasChildNodes()) {
                node = node.getFirstChild();
            } else {
                while (node != root && node.getNextSibling() == null) node = node.getParentNode();
                node = node == root ? null : node.getNextSibling();
            }
        }
    }

    private static String normalize(String id) {
        int start = id.startsWith("+") ? 1 : 0;
        while (start < id.length() - 1 && id.charAt(start) == '0') start++;
        return id.substring(start);
    }

    public static boolean drawingIdentity(Element element) {
        String name = element.getLocalName();
        if (name == null) return false;
        return switch (name) {
            case "docPr" ->
                "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                        .equals(element.getNamespaceURI());
            case "cNvPr" ->
                "http://schemas.openxmlformats.org/drawingml/2006/picture".equals(element.getNamespaceURI());
            default -> false;
        };
    }

    private void indexSource() {
        if (source != null) {
            indexDocument(source);
            source = null;
        }
    }

    public String allocateDrawing() {
        indexSource();
        String id;
        do {
            id = Integer.toString(++drawing);
        } while (drawingIds.contains(id));
        return id;
    }

    public Range allocate(Kind kind) {
        indexSource();
        String name;
        do {
            number++;
            name = kind.prefix + number;
        } while (identifiers.contains(Integer.toString(number))
                || names.contains(name.toLowerCase(java.util.Locale.ROOT)));
        return new Range(BigInteger.valueOf(number), name);
    }
}
