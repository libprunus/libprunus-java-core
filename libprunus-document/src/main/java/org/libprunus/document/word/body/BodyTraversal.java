package org.libprunus.document.word.body;

import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.libprunus.file.OfficeFileDetector;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

final class BodyTraversal {
    private final WordBodyLimits limits;
    private long remaining;

    BodyTraversal(WordBodyLimits limits) {
        this.limits = limits;
        remaining = limits.nodes;
    }

    static final class Stopped extends RuntimeException {
        private static final long serialVersionUID = 1;
        final WordBodyReading result;

        Stopped(WordBodyReading result) {
            super(null, null, false, false);
            this.result = result;
        }
    }

    static Stopped unsupported() {
        return new Stopped(new WordBodyReading.Refused(WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE));
    }

    static Stopped undetermined() {
        return new Stopped(new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED));
    }

    void checkpoint() {
        if (limits.stopped()) throw new Stopped(new WordBodyReading.Cancelled());
    }

    void visit(int depth) {
        checkpoint();
        if (depth > limits.depth) throw new Stopped(new WordBodyReading.StructureLimit(WordBodyStructureLimit.DEPTH));
        if (remaining == 0) throw new Stopped(new WordBodyReading.StructureLimit(WordBodyStructureLimit.NODES));
        remaining--;
    }

    static boolean word(@Nullable String namespace) {
        return OfficeFileDetector.Kind.WORD.isMainNamespace(namespace);
    }

    record Item(Element element, int depth) {
        String name() {
            return word(element.getNamespaceURI()) ? element.getLocalName() : "";
        }

        String attribute(String name) {
            return element.getAttributeNS(element.getNamespaceURI(), name);
        }
    }

    void children(Item parent, Consumer<Item> action) {
        for (Node child = parent.element().getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element) {
                int depth = parent.depth() + 1;
                visit(depth);
                action.accept(new Item(element, depth));
            }
        }
    }

    void blocks(Item parent, Consumer<Item> action) {
        selected(parent, action, false);
    }

    void selected(Item parent, Consumer<Item> action) {
        selected(parent, action, true);
    }

    private void selected(Item parent, Consumer<Item> action, boolean inline) {
        children(parent, child -> {
            if (WordBodyChoices.COMPATIBILITY_NAMESPACE.equals(child.element().getNamespaceURI())
                    && child.element().getLocalName().equals("AlternateContent")) {
                selected(branch(child), action, inline);
            } else {
                switch (child.name()) {
                    case "moveTo", "moveFrom" -> {
                        if (!inline) throw unsupported();
                        if (child.name().equals("moveTo")) selected(child, action, true);
                    }
                    case "ins", "sdt", "sdtContent", "customXml", "smartTag" -> selected(child, action, inline);
                    case "del", "sdtPr", "sdtEndPr", "customXmlPr" -> {}
                    default -> action.accept(child);
                }
            }
        });
    }

    Item branch(Item alternate) {
        class Branches {
            @Nullable
            Item choice;

            @Nullable
            Item fallback;

            boolean sawChoice;
        }
        var branches = new Branches();
        children(alternate, item -> {
            Element element = item.element();
            if (!WordBodyChoices.COMPATIBILITY_NAMESPACE.equals(element.getNamespaceURI())) throw unsupported();
            switch (element.getLocalName()) {
                case "Choice" -> {
                    if (branches.fallback != null) throw unsupported();
                    branches.sawChoice = true;
                    String requires = element.getAttribute("Requires").trim();
                    if (requires.isEmpty()) throw unsupported();
                    boolean supported = true;
                    for (String prefix : requires.split("\\s+")) {
                        String namespace = element.lookupNamespaceURI(prefix);
                        if (namespace == null) throw unsupported();
                        supported &= word(namespace);
                    }
                    if (supported && branches.choice == null) branches.choice = item;
                }
                case "Fallback" -> {
                    if (!branches.sawChoice || branches.fallback != null) throw unsupported();
                    branches.fallback = item;
                }
                default -> throw unsupported();
            }
        });
        if (branches.choice != null) return branches.choice;
        if (branches.fallback != null) return branches.fallback;
        throw unsupported();
    }
}
