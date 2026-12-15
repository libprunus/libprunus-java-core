package org.libprunus.document.markdown;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.commonmark.node.Block;
import org.commonmark.node.BulletList;
import org.commonmark.node.CustomBlock;
import org.commonmark.node.CustomNode;
import org.commonmark.node.Document;
import org.commonmark.node.Link;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;

final class MarkdownRefusalPrefix extends Document {
    private static final class Boundary extends CustomNode {}

    private static final class InlineAncestor extends CustomNode {}

    private static final class BlockAncestor extends CustomBlock {}

    private final MarkdownScan.Outcome refusal;

    private MarkdownRefusalPrefix(MarkdownScan.Outcome refusal) {
        this.refusal = refusal;
    }

    static MarkdownRefusalPrefix before(Node stop, MarkdownScan.Outcome refusal, BooleanSupplier cancelled) {
        var prefix = new MarkdownRefusalPrefix(refusal);
        if (stop instanceof Document || refusal instanceof MarkdownScan.Outcome.Cancelled) return prefix;
        Node branch = new Boundary();
        Node cursor = stop;
        while (!(cursor instanceof Document)) {
            if (cancelled.getAsBoolean()) return new MarkdownRefusalPrefix(new MarkdownScan.Outcome.Cancelled());
            Node parent = Objects.requireNonNull(cursor.getParent());
            Node view = parent instanceof Document ? prefix : ancestor(parent);
            view.appendChild(branch);
            while (true) {
                var previous = cursor.getPrevious();
                if (previous == null) break;
                if (cancelled.getAsBoolean()) return new MarkdownRefusalPrefix(new MarkdownScan.Outcome.Cancelled());
                view.prependChild(previous);
            }
            branch = view;
            cursor = parent;
        }
        return prefix;
    }

    private static Node ancestor(Node node) {
        if (node instanceof Link) return new Link();
        if (node instanceof ListItem) return new ListItem();
        if (node instanceof Paragraph) return new Paragraph();
        if (node instanceof BulletList) return new BulletList();
        if (node instanceof OrderedList) return new OrderedList();
        if (node instanceof Block) return new BlockAncestor();
        return new InlineAncestor();
    }

    MarkdownScan.Outcome refusal() {
        return refusal;
    }
}
