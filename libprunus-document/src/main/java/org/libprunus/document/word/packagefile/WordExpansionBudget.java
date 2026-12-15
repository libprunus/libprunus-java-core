package org.libprunus.document.word.packagefile;

import org.apache.xmlbeans.XmlObject;
import org.w3c.dom.Node;

public final class WordExpansionBudget {
    public enum Counter {
        UNITS,
        XML_BYTES
    }

    public static final class Exceeded extends RuntimeException {
        private static final long serialVersionUID = 1;
        private final Counter counter;

        Exceeded(Counter counter) {
            super(null, null, false, false);
            this.counter = counter;
        }

        public Counter counter() {
            return counter;
        }
    }

    public record Cost(long units, long bytes) {
        public Cost {
            if (units < 0 || bytes < 0) throw new IllegalArgumentException("Negative expansion cost");
        }
    }

    private final long maximumUnits;
    private final long maximumBytes;
    private long units;
    private long bytes;

    public WordExpansionBudget(long maximumUnits, long maximumBytes) {
        this.maximumUnits = maximumUnits;
        this.maximumBytes = maximumBytes;
    }

    public void charge(Cost cost, long copies) {
        if (copies < 0) throw new IllegalArgumentException("Negative repetition count");
        if (copies == 0) return;
        if (cost.units() > (maximumUnits - units) / copies) throw new Exceeded(Counter.UNITS);
        if (cost.bytes() > (maximumBytes - bytes) / copies) throw new Exceeded(Counter.XML_BYTES);
        units += cost.units() * copies;
        bytes += cost.bytes() * copies;
    }

    public long units() {
        return units;
    }

    public long bytes() {
        return bytes;
    }

    public static long escapedBytes(String text) {
        long size = 0;
        for (int index = 0; index < text.length(); ) {
            int point = text.codePointAt(index);
            size += switch (point) {
                case '&' -> 5;
                case '<', '>' -> 4;
                case '"', '\'', '\n', '\r', '\t' -> 6;
                default -> point < 128 ? 1 : point < 2048 ? 2 : point < 65536 ? 3 : 4;
            };
            index += Character.charCount(point);
        }
        return size;
    }

    private static long namespaceBytes(Node node) {
        String uri = node.getNamespaceURI();
        if (uri == null || uri.isEmpty()) return 0;
        String prefix = node.getPrefix();
        return 10 + (prefix == null ? 0 : escapedBytes(prefix) + 1) + escapedBytes(uri);
    }

    public void copy(XmlObject prototype, long copies) {
        if (copies == 0) return;
        Node root = prototype.getDomNode();
        Node node = root;
        while (node != null) {
            long bytesForNode = 0;
            if (node.getNodeType() == Node.ELEMENT_NODE) {
                bytesForNode = 5 + 2 * escapedBytes(node.getNodeName()) + namespaceBytes(node);
                var attributes = node.getAttributes();
                for (int index = 0; index < attributes.getLength(); index++) {
                    Node attribute = attributes.item(index);
                    bytesForNode += 4
                            + escapedBytes(attribute.getNodeName())
                            + escapedBytes(attribute.getNodeValue())
                            + namespaceBytes(attribute);
                }
            } else if (node.getNodeValue() != null) {
                bytesForNode = escapedBytes(node.getNodeValue())
                        + switch (node.getNodeType()) {
                            case Node.COMMENT_NODE -> 7;
                            case Node.CDATA_SECTION_NODE -> 12;
                            case Node.PROCESSING_INSTRUCTION_NODE -> 5 + escapedBytes(node.getNodeName());
                            default -> 0;
                        };
            }
            charge(new Cost(1, bytesForNode), copies);
            if (node.hasChildNodes()) {
                node = node.getFirstChild();
            } else {
                while (node != root && node.getNextSibling() == null) node = node.getParentNode();
                node = node == root ? null : node.getNextSibling();
            }
        }
    }
}
