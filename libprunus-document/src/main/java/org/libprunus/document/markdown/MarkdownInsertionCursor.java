package org.libprunus.document.markdown;

import java.util.Iterator;
import java.util.List;
import org.commonmark.node.Node;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownInsertions.At;
import org.libprunus.document.markdown.MarkdownSource.Insertion;

final class MarkdownInsertionCursor {
    private final MarkdownTree template;
    private final Iterator<Insertion> insertions;
    private @Nullable Insertion next;
    private @Nullable At previous;

    MarkdownInsertionCursor(MarkdownTree template, List<Insertion> insertions) {
        this.template = template;
        this.insertions = insertions.iterator();
        advance();
    }

    @Nullable
    Insertion at(Node node) {
        return next != null && MarkdownInsertions.node(position(next)) == node ? next : null;
    }

    At consume(Insertion insertion) {
        At at = position(insertion);
        if (at.template() != template || previous != null && !MarkdownInsertions.follows(at, previous)) {
            throw MarkdownPlanBuilder.misplaced(at.ordinal());
        }
        previous = at;
        advance();
        return at;
    }

    void complete() {
        if (next != null) {
            throw MarkdownPlanBuilder.misplaced(position(next).ordinal());
        }
    }

    private void advance() {
        next = insertions.hasNext() ? insertions.next() : null;
    }

    static At position(Insertion insertion) {
        return switch (insertion) {
            case Insertion.Text text -> text.at();
            case Insertion.Markdown markdown -> markdown.at();
        };
    }
}
