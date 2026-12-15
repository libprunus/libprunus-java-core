package org.libprunus.document.markdown;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.ext.footnotes.FootnoteReference;
import org.commonmark.node.Block;
import org.commonmark.node.DefinitionMap;
import org.commonmark.node.Image;
import org.commonmark.node.ListBlock;
import org.commonmark.node.Node;
import org.jspecify.annotations.Nullable;

final class MarkdownScan {
    private enum Status {
        COMPLETE,
        TOO_DEEP,
        LISTS_TOO_DEEP,
        TOO_MANY_NODES,
        CANCELLED
    }

    sealed interface Outcome {
        final class Complete implements Outcome {
            private final long nodes;
            private final Map<String, FootnoteDefinition> referenced;
            private final int references;

            private Complete(MarkdownScan scan) {
                nodes = scan.nodes;
                referenced = scan.referenced;
                references = scan.references;
            }

            long nodes() {
                return nodes;
            }

            Map<String, FootnoteDefinition> referenced() {
                return referenced;
            }

            int references() {
                return references;
            }
        }

        record TooDeep() implements Outcome {}

        record ListsTooDeep() implements Outcome {}

        record TooManyNodes() implements Outcome {}

        record Cancelled() implements Outcome {}
    }

    static final class Builder {
        private final Node tree;
        private int maximumNesting;
        private int maximumListDepth = Integer.MAX_VALUE;
        private long maximumNodes;
        private @Nullable BooleanSupplier cancellation;

        private Builder(Node tree) {
            this.tree = tree;
        }

        Builder maximumNesting(int maximumNesting) {
            this.maximumNesting = maximumNesting;
            return this;
        }

        Builder maximumListDepth(int maximumListDepth) {
            this.maximumListDepth = maximumListDepth;
            return this;
        }

        Builder maximumNodes(long maximumNodes) {
            this.maximumNodes = maximumNodes;
            return this;
        }

        Builder cancelledWhen(BooleanSupplier cancellation) {
            this.cancellation = cancellation;
            return this;
        }

        MarkdownScan build() {
            return new MarkdownScan(this);
        }
    }

    private static final int CANCELLATION_INTERVAL = 256;

    private final Node tree;
    private final int maximumNesting;
    private final int maximumListDepth;
    private final long maximumNodes;
    private final BooleanSupplier cancellation;
    private boolean hasDefinitions;
    private Map<String, FootnoteDefinition> referenced = Map.of();
    private long nodes;
    private int references;
    private Status status = Status.COMPLETE;

    private MarkdownScan(Builder builder) {
        tree = builder.tree;
        maximumNesting = builder.maximumNesting;
        maximumListDepth = builder.maximumListDepth;
        maximumNodes = builder.maximumNodes;
        cancellation = Objects.requireNonNull(builder.cancellation);
    }

    static Builder forTree(Node tree) {
        return new Builder(tree);
    }

    Outcome scan() {
        inspect();
        if (status == Status.COMPLETE && hasDefinitions) {
            var definitions = indexDefinitions();
            if (status == Status.COMPLETE) {
                countReferences(definitions);
            }
        }
        return outcome();
    }

    Node protectBeforeExtensions() {
        Node stop = inspect();
        if (status == Status.COMPLETE) return tree;
        return MarkdownRefusalPrefix.before(stop, outcome(), cancellation);
    }

    Outcome decideAfterExtensions() {
        if (!(tree instanceof MarkdownRefusalPrefix prefix)) return scan();
        if (prefix.getFirstChild() == null) return prefix.refusal();
        inspect();
        return status == Status.COMPLETE ? prefix.refusal() : outcome();
    }

    private Outcome outcome() {
        return switch (status) {
            case COMPLETE -> new Outcome.Complete(this);
            case TOO_DEEP -> new Outcome.TooDeep();
            case LISTS_TOO_DEEP -> new Outcome.ListsTooDeep();
            case TOO_MANY_NODES -> new Outcome.TooManyNodes();
            case CANCELLED -> new Outcome.Cancelled();
        };
    }

    private Node inspect() {
        if (cancellation.getAsBoolean()) {
            status = Status.CANCELLED;
            return tree;
        }

        int inlineDepth = 0;
        int listDepth = 0;
        Node node = tree;
        while (true) {
            if (nodes != 0 && nodes % CANCELLATION_INTERVAL == 0 && cancellation.getAsBoolean()) {
                status = Status.CANCELLED;
                return tree;
            }
            if (nodes >= maximumNodes) {
                status = Status.TOO_MANY_NODES;
                return node;
            }
            nodes++;

            Node next = node.getFirstChild();
            if (node != tree && !(node instanceof Block) && next != null) {
                if (inlineDepth >= maximumNesting) {
                    status = Status.TOO_DEEP;
                    return node;
                }
                inlineDepth++;
            }
            if (node instanceof ListBlock) {
                if (listDepth >= maximumListDepth) {
                    status = Status.LISTS_TOO_DEEP;
                    return node;
                }
                listDepth++;
            }

            while (next == null) {
                if (node == tree) {
                    return tree;
                }
                hasDefinitions |= node instanceof FootnoteDefinition;
                if (node instanceof ListBlock) {
                    listDepth--;
                }
                if (!(node instanceof Block) && node.getFirstChild() != null) {
                    inlineDepth--;
                }
                next = node.getNext();
                if (next == null) {
                    node = Objects.requireNonNull(node.getParent());
                }
            }
            node = next;
        }
    }

    private DefinitionMap<FootnoteDefinition> indexDefinitions() {
        var indexed = new DefinitionMap<>(FootnoteDefinition.class);
        Node node = tree;
        long visited = 0;
        while (true) {
            if (++visited % CANCELLATION_INTERVAL == 0 && cancellation.getAsBoolean()) {
                status = Status.CANCELLED;
                return indexed;
            }
            Node next = node.getFirstChild();
            while (next == null) {
                if (node == tree) {
                    return indexed;
                }
                if (node instanceof FootnoteDefinition definition) {
                    indexed.putIfAbsent(definition.getLabel(), definition);
                }
                next = node.getNext();
                if (next == null) {
                    node = Objects.requireNonNull(node.getParent());
                }
            }
            node = next;
        }
    }

    private void countReferences(DefinitionMap<FootnoteDefinition> indexed) {
        Node node = tree.getFirstChild();
        long visited = 0;
        while (node != null) {
            if (visited++ % CANCELLATION_INTERVAL == 0 && cancellation.getAsBoolean()) {
                status = Status.CANCELLED;
                return;
            }
            if (node instanceof FootnoteReference reference) {
                recordReference(reference, indexed);
            }
            node = following(node, !(node instanceof FootnoteDefinition || node instanceof Image));
        }
    }

    private void recordReference(FootnoteReference reference, DefinitionMap<FootnoteDefinition> indexed) {
        if (referenced.isEmpty()) {
            referenced = new HashMap<>();
        }
        String label = reference.getLabel();
        FootnoteDefinition definition = referenced.get(label);
        if (definition == null) {
            definition = Objects.requireNonNull(indexed.get(label));
            referenced.put(label, definition);
        }
        references++;
    }

    private @Nullable Node following(Node node, boolean entering) {
        Node next = entering ? node.getFirstChild() : null;
        Node current = node;
        while (next == null) {
            next = current.getNext();
            if (next == null) {
                current = Objects.requireNonNull(current.getParent());
                if (current == tree) {
                    return null;
                }
            }
        }
        return next;
    }
}
