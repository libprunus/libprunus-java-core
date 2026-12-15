package org.libprunus.document.markdown;

import java.util.Map;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;

@MarkdownInternal
public final class MarkdownTree {
    private final Node root;
    private final String source;
    private final MarkdownShape shape;
    private final Map<String, FootnoteDefinition> referencedDefinitions;
    private final boolean holdsFootnotes;
    private final long tableCellBound;

    MarkdownTree(Node root, String source, MarkdownScan.Outcome.Complete scan, long tableCellBound) {
        this.root = root;
        this.source = source;
        Node first = root.getFirstChild();
        this.shape = first == null || first instanceof Paragraph && first.getNext() == null
                ? MarkdownShape.INLINE
                : MarkdownShape.BLOCK;
        this.referencedDefinitions = scan.referenced();
        this.holdsFootnotes = scan.references() > 0;
        this.tableCellBound = tableCellBound;
    }

    public MarkdownShape shape() {
        return shape;
    }

    public boolean holdsFootnotes() {
        return holdsFootnotes;
    }

    long tableCellBound() {
        return tableCellBound;
    }

    @MarkdownInternal(wordOnly = true)
    public Node root() {
        return root;
    }

    @MarkdownInternal(wordOnly = true)
    public Map<String, FootnoteDefinition> referencedDefinitions() {
        return referencedDefinitions;
    }

    String source() {
        return source;
    }

    static boolean hidden(Node node) {
        return node instanceof FootnoteDefinition || node instanceof LinkReferenceDefinition;
    }
}
