package org.libprunus.document.word.template;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.xwpf.usermodel.XWPFRelation;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.markdown.content.MarkdownDestinations;
import org.libprunus.document.word.packagefile.WordPolicy;
import org.libprunus.document.word.structure.content.WordElement;
import org.libprunus.file.OfficeOpc;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

final class MarkdownTemplateLinks {
    private static final String RELATIONSHIPS = OfficeOpc.OFFICE_RELATIONSHIPS_NAMESPACE;

    private record Source(PackagePart part, Node root) {}

    private final Map<Source, Set<String>> replaced = new HashMap<>();

    void rebuild(Element outer, PackagePart part) {
        String id = outer.hasAttributeNS(RELATIONSHIPS, "id") ? outer.getAttributeNS(RELATIONSHIPS, "id") : "";
        String targetId = checkedId(id, part);
        Node parent = outer.getParentNode();
        recordReplacement(outer, part, id);
        if (targetId != null && !targetId.equals(id)) {
            outer.setAttributeNS(RELATIONSHIPS, "r:id", targetId);
            recordReplacement(outer, part, targetId);
        }
        Element segment = null;
        while (outer.hasChildNodes()) {
            Node child = outer.getFirstChild();
            if (isLink(child)) {
                segment = null;
                Element inserted = (Element) parent.insertBefore(child, outer);
                if (!inserted.hasAttributeNS(RELATIONSHIPS, "id")
                        && !inserted.hasAttributeNS(WordElement.WORD_NAMESPACE, "anchor")) {
                    unwrap(inserted);
                }
            } else if (targetId == null) {
                parent.insertBefore(child, outer);
            } else {
                if (segment == null) {
                    segment = (Element) parent.insertBefore(outer.cloneNode(false), outer);
                }
                segment.appendChild(child);
            }
        }
        parent.removeChild(outer);
    }

    private void recordReplacement(Element link, PackagePart part, String id) {
        if (id.isEmpty()) return;
        Node root = link;
        while (root.getParentNode() != null) root = root.getParentNode();
        replaced.computeIfAbsent(new Source(part, root), ignored -> new HashSet<>())
                .add(id);
    }

    private static boolean isLink(Node node) {
        return WordElement.WORD_NAMESPACE.equals(node.getNamespaceURI()) && "hyperlink".equals(node.getLocalName());
    }

    private static void unwrap(Element link) {
        Node parent = link.getParentNode();
        while (link.hasChildNodes()) parent.insertBefore(link.getFirstChild(), link);
        parent.removeChild(link);
    }

    private static @Nullable String checkedId(String id, PackagePart part) {
        if (id.isEmpty()) return id;
        var relationship = part.getRelationship(id);
        if (relationship == null || !WordPolicy.isHyperlink(relationship.getRelationshipType())) return null;
        if (relationship.getTargetMode() != TargetMode.EXTERNAL) return id;
        String target = relationship.getTargetURI().toString();
        String encoded = MarkdownDestinations.checked(target);
        if (encoded.isEmpty()) return null;
        if (target.equals(encoded)) return id;
        return part.addExternalRelationship(encoded, XWPFRelation.HYPERLINK.getRelation())
                .getId();
    }

    // Several links, including untouched links in the same part, can share one relationship.
    void finish() {
        replaced.forEach((source, candidates) -> {
            Node root = source.root();
            Node node = root;
            while (node != null && !candidates.isEmpty()) {
                if (node instanceof Element element) {
                    var attributes = element.getAttributes();
                    for (int index = 0; index < attributes.getLength(); index++) {
                        var attribute = attributes.item(index);
                        if (RELATIONSHIPS.equals(attribute.getNamespaceURI()))
                            candidates.remove(attribute.getNodeValue());
                    }
                }
                if (node.hasChildNodes()) {
                    node = node.getFirstChild();
                } else {
                    while (node != root && node.getNextSibling() == null) node = node.getParentNode();
                    node = node == root ? null : node.getNextSibling();
                }
            }
            candidates.forEach(source.part()::removeRelationship);
        });
        replaced.clear();
    }
}
