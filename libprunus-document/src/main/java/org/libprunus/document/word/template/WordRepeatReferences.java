package org.libprunus.document.word.template;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import org.apache.xmlbeans.XmlObject;
import org.libprunus.document.word.packagefile.WordExpansionBudget;
import org.libprunus.document.word.structure.content.WordElement;
import org.libprunus.document.word.structure.content.WordIdentities;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

final class WordRepeatReferences {
    private static final String WORD = WordElement.WORD_NAMESPACE;
    private final Map<String, String> starts = new LinkedHashMap<>();
    private final Set<String> ends = new HashSet<>();
    private final Set<String> names = new HashSet<>();

    private record Drawing(String namespace, String id) {
        static Drawing of(Element element) {
            return new Drawing(element.getNamespaceURI(), element.getAttribute("id"));
        }
    }

    private final Set<Drawing> drawings = new java.util.LinkedHashSet<>();
    private boolean otherIdentity;
    private boolean field;

    void examine(XmlObject prototype) {
        visit(prototype, element -> {
            var attributes = element.getAttributes();
            for (int index = 0; index < attributes.getLength(); index++) {
                String name = attributes.item(index).getLocalName();
                if ("paraId".equals(name)
                        || "anchorId".equals(name)
                        || "editId".equals(name)
                        || "textId".equals(name)) {
                    otherIdentity = true;
                }
            }
            if (WordIdentities.drawingIdentity(element)) {
                if (!element.hasAttribute("id") || !drawings.add(Drawing.of(element))) otherIdentity = true;
                return;
            }
            if (!WORD.equals(element.getNamespaceURI())) {
                if (element.hasAttribute("id") || element.hasAttribute("spid")) otherIdentity = true;
                return;
            }
            switch (element.getLocalName()) {
                case "bookmarkStart" -> {
                    if (!element.hasAttributeNS(WORD, "name") || !element.hasAttributeNS(WORD, "id")) {
                        otherIdentity = true;
                        return;
                    }
                    String name = element.getAttributeNS(WORD, "name").toLowerCase(Locale.ROOT);
                    String id = element.getAttributeNS(WORD, "id");
                    if (name.isEmpty() || id.isEmpty() || !names.add(name) || starts.putIfAbsent(id, name) != null) {
                        otherIdentity = true;
                    }
                }
                case "bookmarkEnd" -> {
                    if (!element.hasAttributeNS(WORD, "id") || !ends.add(element.getAttributeNS(WORD, "id")))
                        otherIdentity = true;
                }
                case "fldSimple", "instrText" -> field = true;
                default -> {
                    if (element.hasAttributeNS(WORD, "id")
                            || element.getLocalName().equals("id")) otherIdentity = true;
                }
            }
        });
    }

    boolean canCopy(int count) {
        return starts.keySet().equals(ends)
                && (count == 1 || !otherIdentity && (starts.isEmpty() && drawings.isEmpty() || !field));
    }

    // A field may name a bookmark of the removed slice; references from outside the slice are not resolved.
    boolean canRemove() {
        return starts.keySet().equals(ends) && !otherIdentity && (starts.isEmpty() || !field);
    }

    boolean needsMapping() {
        return !starts.isEmpty() || !drawings.isEmpty();
    }

    Copy next(WordIdentities identities, WordExpansionBudget budget) {
        var copy = new Copy();
        for (var entry : starts.entrySet()) {
            budget.charge(new WordExpansionBudget.Cost(2, 128), 1);
            var range = identities.allocate(WordIdentities.Kind.COPY);
            copy.byId.put(entry.getKey(), range);
            copy.byName.put(entry.getValue(), range.name());
        }
        for (var drawing : drawings) {
            budget.charge(new WordExpansionBudget.Cost(1, 16), 1);
            copy.drawings.put(drawing, identities.allocateDrawing());
        }
        return copy;
    }

    static final class Copy {
        private final Map<String, WordIdentities.Range> byId = new HashMap<>();
        private final Map<String, String> byName = new HashMap<>();
        private final Map<Drawing, String> drawings = new HashMap<>();

        void rewrite(XmlObject clone) {
            visit(clone, element -> {
                if (WordIdentities.drawingIdentity(element)) {
                    element.setAttribute("id", drawings.get(Drawing.of(element)));
                    return;
                }
                if (!WORD.equals(element.getNamespaceURI())) return;
                switch (element.getLocalName()) {
                    case "bookmarkStart", "bookmarkEnd" -> {
                        var range = Objects.requireNonNull(byId.get(element.getAttributeNS(WORD, "id")));
                        element.setAttributeNS(WORD, "w:id", range.id().toString());
                        if (element.getLocalName().equals("bookmarkStart")) {
                            element.setAttributeNS(WORD, "w:name", range.name());
                        }
                    }
                    case "hyperlink" -> {
                        if (!element.hasAttributeNS(WORD, "anchor")) return;
                        String anchor = element.getAttributeNS(WORD, "anchor");
                        String replacement = byName.get(anchor.toLowerCase(Locale.ROOT));
                        if (replacement != null) element.setAttributeNS(WORD, "w:anchor", replacement);
                    }
                    default -> {}
                }
            });
        }
    }

    private static void visit(XmlObject xml, Consumer<Element> action) {
        Node root = xml.getDomNode();
        Node node = root;
        while (node != null) {
            if (node instanceof Element element) action.accept(element);
            if (node.hasChildNodes()) {
                node = node.getFirstChild();
            } else {
                while (node != root && node.getNextSibling() == null) node = node.getParentNode();
                node = node == root ? null : node.getNextSibling();
            }
        }
    }
}
