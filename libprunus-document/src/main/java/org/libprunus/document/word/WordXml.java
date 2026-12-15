package org.libprunus.document.word;

import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

final class WordXml {
    static final String RELATIONSHIPS_NAMESPACE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    private final String namespace;

    WordXml(String namespace) {
        this.namespace = namespace;
    }

    String namespace() {
        return namespace;
    }

    boolean is(@Nullable Node node, String name) {
        return node instanceof Element element
                && name.equals(element.getLocalName())
                && namespace.equals(element.getNamespaceURI());
    }

    String name(Node node) {
        return namespace.equals(node.getNamespaceURI()) && node.getLocalName() != null ? node.getLocalName() : "";
    }

    @Nullable
    Element child(Element parent, String name) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (is(node, name)) return (Element) node;
        }
        return null;
    }

    List<Element> children(Element parent, String name) {
        var result = new ArrayList<Element>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (is(node, name)) result.add((Element) node);
        }
        return result;
    }

    static List<Element> elements(Element parent) {
        var result = new ArrayList<Element>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) result.add(element);
        }
        return result;
    }

    List<Element> descendants(Element root, String name) {
        var result = new ArrayList<Element>();
        var nodes = root.getElementsByTagNameNS(namespace, name);
        for (int index = 0; index < nodes.getLength(); index++) result.add((Element) nodes.item(index));
        return result;
    }

    String attribute(Element element, String name) {
        String value = element.getAttributeNS(namespace, name);
        return value.isEmpty() ? element.getAttribute(name) : value;
    }

    boolean hasAttribute(Element element, String name) {
        return element.hasAttributeNS(namespace, name) || element.hasAttribute(name);
    }

    String value(@Nullable Element element) {
        return element == null ? "" : attribute(element, "val");
    }

    void set(Element element, String name, String value) {
        element.setAttributeNS(namespace, prefix(element) + name, value);
    }

    String prefix(Element context) {
        String prefix = context.lookupPrefix(namespace);
        return prefix == null || prefix.isEmpty() ? "w:" : prefix + ":";
    }

    Element create(Element context, String name) {
        Document owner = context.getOwnerDocument();
        return owner.createElementNS(namespace, prefix(context) + name);
    }

    Element create(Element context, String name, String value) {
        Element created = create(context, name);
        set(created, "val", value);
        return created;
    }

    Element textElement(Element context, String name, String text) {
        Element created = create(context, name);
        created.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
        created.setTextContent(text);
        return created;
    }

    // Properties precede every other child of their owner in the schema sequence.
    Element property(Element parent, String name) {
        Element existing = child(parent, name);
        if (existing != null) return existing;
        Element created = create(parent, name);
        parent.insertBefore(created, parent.getFirstChild());
        return created;
    }

    static boolean connected(Node node) {
        Node current = node;
        while (current != null) {
            if (current.getNodeType() == Node.DOCUMENT_NODE) return true;
            current = current.getParentNode();
        }
        return false;
    }

    static boolean booleanValue(String value) {
        return switch (value) {
            case "0", "false", "off" -> false;
            default -> true;
        };
    }

    boolean toggle(@Nullable Element property) {
        if (property == null) return false;
        return booleanValue(attribute(property, "val"));
    }

    static void unwrap(Element wrapper) {
        Node parent = wrapper.getParentNode();
        while (wrapper.hasChildNodes()) parent.insertBefore(wrapper.getFirstChild(), wrapper);
        parent.removeChild(wrapper);
    }

    static void remove(Node node) {
        Node parent = node.getParentNode();
        if (parent != null) parent.removeChild(node);
    }
}
