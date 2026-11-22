package org.libprunus.document.word;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.ext.footnotes.FootnoteReference;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.ListBlock;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.jspecify.annotations.Nullable;

final class MarkdownScan {
    private static final Pattern LABEL_WHITESPACE = Pattern.compile("[ \t\r\n]+");

    private final Node tree;
    private final CharSequence source;
    private final long cellLimit;
    private Map<String, FootnoteDefinition> definitions = Map.of();
    private Map<String, FootnoteDefinition> referenced = Map.of();
    private long copiedCharacters;
    private long copiedCells;
    private int references;
    private boolean tooDeep;

    private MarkdownScan(Node tree, CharSequence source, long cellLimit) {
        this.tree = tree;
        this.source = source;
        this.cellLimit = cellLimit;
    }

    // The source must be the text the tree was parsed from.
    static MarkdownScan of(Node tree, CharSequence source, int maximumNesting, long cellLimit) {
        MarkdownScan scan = new MarkdownScan(tree, source, cellLimit);
        scan.tooDeep = scan.nestsTooDeep(maximumNesting);
        if (!scan.tooDeep && !scan.definitions.isEmpty()) {
            scan.countReferences();
        }
        return scan;
    }

    // The parser's label normalization (Escaping.normalizeLabelContent), which decides whether a reference has a
    // definition.
    static String normalized(String label) {
        String folded = label.trim().toLowerCase(Locale.ROOT).toUpperCase(Locale.ROOT);
        return LABEL_WHITESPACE.matcher(folded).replaceAll(" ");
    }

    boolean tooDeep() {
        return tooDeep;
    }

    Map<String, FootnoteDefinition> referenced() {
        return referenced;
    }

    long copiedCharacters() {
        return copiedCharacters;
    }

    long copiedCells() {
        return copiedCells;
    }

    int references() {
        return references;
    }

    private boolean nestsTooDeep(int maximumNesting) {
        int depth = 0;
        Node node = tree.getFirstChild();
        while (node != null) {
            if (node instanceof FootnoteDefinition definition) {
                register(definition);
            }
            if (isNesting(node) && ++depth > maximumNesting) {
                return true;
            }
            Node next = holdsBlocks(node) ? node.getFirstChild() : null;
            Node current = node;
            while (next == null) {
                if (isNesting(current)) {
                    depth--;
                }
                next = current.getNext();
                if (next == null) {
                    current = current.getParent();
                    if (current == tree) {
                        return false;
                    }
                }
            }
            node = next;
        }
        return false;
    }

    private void register(FootnoteDefinition definition) {
        if (definitions.isEmpty()) {
            definitions = new HashMap<>();
        }
        definitions.putIfAbsent(normalized(definition.getLabel()), definition);
    }

    private void countReferences() {
        referenced = new HashMap<>();
        Map<FootnoteDefinition, Integer> counts = new HashMap<>();
        Node node = tree.getFirstChild();
        while (node != null) {
            if (node instanceof FootnoteReference reference) {
                references++;
                counts.merge(referenced.computeIfAbsent(reference.getLabel(), this::definitionOf), 1, Integer::sum);
            }
            node = following(node, !(node instanceof FootnoteDefinition));
        }
        for (Map.Entry<FootnoteDefinition, Integer> count : counts.entrySet()) {
            countCopies(count.getKey(), count.getValue() - 1);
        }
    }

    private void countCopies(FootnoteDefinition definition, int copies) {
        if (copies == 0) {
            return;
        }
        SourceSpan first = definition.getSourceSpans().getFirst();
        SourceSpan last = definition.getSourceSpans().getLast();
        int start = first.getInputIndex();
        int end = last.getInputIndex() + last.getLength();
        copiedCharacters += (long) copies * (end - start);
        if (copiedCells <= cellLimit) {
            long cells = MarkdownTableBound.of(source, start, end, cellLimit);
            copiedCells = cells > cellLimit ? cells : copiedCells + copies * cells;
        }
    }

    private FootnoteDefinition definitionOf(String label) {
        return Objects.requireNonNull(definitions.get(normalized(label)));
    }

    private @Nullable Node following(Node node, boolean entering) {
        Node next = entering ? node.getFirstChild() : null;
        Node current = node;
        while (next == null) {
            next = current.getNext();
            if (next == null) {
                current = current.getParent();
                if (current == tree) {
                    return null;
                }
            }
        }
        return next;
    }

    private static boolean isNesting(Node node) {
        return node instanceof BlockQuote || node instanceof ListBlock;
    }

    private static boolean holdsBlocks(Node node) {
        return isNesting(node) || node instanceof ListItem || node instanceof FootnoteDefinition;
    }
}
