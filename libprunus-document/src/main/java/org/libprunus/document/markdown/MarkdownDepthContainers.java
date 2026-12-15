package org.libprunus.document.markdown;

import static org.libprunus.document.markdown.MarkdownDepthSyntax.CODE_INDENT;

import java.util.Arrays;
import org.libprunus.document.markdown.MarkdownDepthRules.Container;
import org.libprunus.document.rendering.MarkdownLimits;

final class MarkdownDepthContainers {
    private static final Container[] CONTAINERS = Container.values();

    private final MarkdownDepthSyntax syntax;
    private final int capacityLimit;
    private byte[] kinds;
    private int[] continuation;

    private int depth;
    private int containerNesting;
    private int listDepth;

    MarkdownDepthContainers(MarkdownDepthSyntax syntax, int sourceLength, int parserLimit) {
        this.syntax = syntax;
        capacityLimit = (int) Math.min(Integer.MAX_VALUE, Math.min(2L * sourceLength, parserLimit + 1L));
        int capacity = Math.min(capacityLimit, MarkdownLimits.PARSER_NESTING + 1);
        kinds = new byte[capacity];
        continuation = new int[capacity];
    }

    int depth() {
        return depth;
    }

    int containerNesting() {
        return containerNesting;
    }

    int listDepth() {
        return listDepth;
    }

    int match() {
        int matched = 0;
        while (matched < depth) {
            syntax.findNonSpace();
            if (!continues(matched)) {
                break;
            }
            matched++;
        }
        return matched;
    }

    private boolean continues(int frame) {
        return switch (kind(frame)) {
            case QUOTE -> {
                if (!syntax.quote()) {
                    yield false;
                }
                syntax.moveToColumn(syntax.quoteColumn());
                yield true;
            }
            case LIST -> true;
            case LIST_ITEM -> continueItem(continuation[frame]);
            case FOOTNOTE -> {
                if (syntax.indented()) {
                    // The footnote parser uses an absolute column.
                    syntax.moveToColumn(CODE_INDENT);
                    yield true;
                }
                yield syntax.blank();
            }
        };
    }

    private boolean continueItem(int itemIndent) {
        if (syntax.blank()) {
            if (itemIndent < 0) {
                return false;
            }
            syntax.moveToNonSpace();
            return true;
        }

        int required = Math.abs(itemIndent);
        if (syntax.indent < required) {
            return false;
        }
        syntax.moveToColumn(syntax.column + required);
        return true;
    }

    void closeTo(int matched) {
        while (depth > matched) {
            switch (kind(--depth)) {
                case QUOTE -> containerNesting--;
                case LIST -> {
                    containerNesting--;
                    listDepth--;
                }
                case LIST_ITEM, FOOTNOTE -> {}
            }
        }
    }

    boolean open(Container container) {
        switch (container) {
            case QUOTE -> openQuote();
            case FOOTNOTE -> openFootnote();
            case LIST_ITEM -> {
                return openListItem();
            }
            case LIST -> throw new IllegalStateException("Lists open through list items");
        }
        return true;
    }

    private void openQuote() {
        prepareParent();
        push(Container.QUOTE, 0);
        syntax.moveToColumn(syntax.quoteColumn());
    }

    private void openFootnote() {
        prepareParent();
        push(Container.FOOTNOTE, 0);
        syntax.moveToIndex(syntax.markerEnd);
    }

    private boolean openListItem() {
        int parent = depth - 1;
        if (parent < 0 || kind(parent) != Container.LIST || continuation[parent] != syntax.listMarker) {
            if (depth == Integer.MAX_VALUE - 1 && kind(parent) != Container.LIST) return false;
            prepareParent();
            push(Container.LIST, syntax.listMarker);
        }

        // A negative item indent records that the item has no child blocks yet.
        push(Container.LIST_ITEM, syntax.column - syntax.listContentColumn);
        syntax.moveToColumn(syntax.listContentColumn);
        return true;
    }

    void prepareParent() {
        int parent = depth - 1;
        if (parent >= 0 && kind(parent) == Container.LIST) {
            closeTo(parent);
            parent--;
        }
        if (parent >= 0 && kind(parent) == Container.LIST_ITEM) {
            continuation[parent] = Math.abs(continuation[parent]);
        }
    }

    private Container kind(int frame) {
        return CONTAINERS[kinds[frame]];
    }

    private void push(Container container, int value) {
        if (depth == kinds.length) {
            int next = Math.toIntExact(Math.min(capacityLimit, Math.max(depth + 1L, depth * 2L)));
            if (next <= depth) throw new IllegalStateException("Container capacity exhausted");
            kinds = Arrays.copyOf(kinds, next);
            continuation = Arrays.copyOf(continuation, next);
        }
        kinds[depth] = (byte) container.ordinal();
        continuation[depth] = value;
        depth++;
        switch (container) {
            case QUOTE -> containerNesting++;
            case LIST -> {
                containerNesting++;
                listDepth++;
            }
            case LIST_ITEM, FOOTNOTE -> {}
        }
    }
}
