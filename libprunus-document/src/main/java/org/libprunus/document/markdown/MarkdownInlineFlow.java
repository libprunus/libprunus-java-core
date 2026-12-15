package org.libprunus.document.markdown;

import java.nio.CharBuffer;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownLiteralProjection.Range;
import org.libprunus.document.markdown.MarkdownOccurrence.Placement;

final class MarkdownInlineFlow {
    enum Origin {
        TRANSFORMED,
        INSERTED
    }

    private @Nullable CharBuffer borrowed;
    private @Nullable StringBuilder combined;
    private @Nullable List<Touch> changes;
    private int length;
    private Placement.@Nullable Input pendingBreak;

    void add(String value, Range range, MarkdownInlineContext context, @Nullable Placement transformed) {
        if (context.insideLabel()) {
            endText();
        } else {
            collect(value, range, transformed, Origin.TRANSFORMED);
        }
        trackBreak(value, range, null);
    }

    void insert(String value, Range range, MarkdownInlineContext context, Placement.Input insertion) {
        if (context.insideLabel()) {
            endText();
        } else {
            collect(value, range, insertion, Origin.INSERTED);
        }
        trackBreak(value, range, insertion);
    }

    private void collect(String value, Range range, @Nullable Placement placement, Origin origin) {
        int end = length + range.endExclusive() - range.start();
        if (placement != null) {
            if (changes == null) {
                changes = new ArrayList<>();
            }
            changes.add(new Touch(placement, new Range(length, end), origin));
        }
        if (length != end) {
            if (borrowed == null) {
                borrowed = CharBuffer.wrap(value, range.start(), range.endExclusive());
            } else {
                if (combined == null) {
                    combined = new StringBuilder().append(borrowed);
                }
                combined.append(value, range.start(), range.endExclusive());
            }
            length = end;
        }
    }

    private void trackBreak(String value, Range range, Placement.@Nullable Input insertion) {
        if (insertion != null || pendingBreak != null) {
            for (int index = range.start(); index < range.endExclusive(); index++) {
                char character = value.charAt(index);
                if (character == '\n' && insertion != null) {
                    pendingBreak = insertion;
                } else if (!Character.isWhitespace(character)) {
                    pendingBreak = null;
                }
            }
        }
    }

    void visibleNode() {
        endText();
        pendingBreak = null;
    }

    void endText() {
        CharSequence text = combined == null ? borrowed : combined;
        if (changes != null && text != null) {
            var misplaced = MarkdownAutolinks.firstAffected(text, changes);
            if (misplaced != null) {
                throw misplaced.misplaced();
            }
        }
        length = 0;
        borrowed = null;
        combined = null;
        changes = null;
    }

    void finish() {
        endText();
        if (pendingBreak != null) {
            throw pendingBreak.misplaced();
        }
    }

    record Touch(Placement placement, Range range, Origin origin) {}
}
