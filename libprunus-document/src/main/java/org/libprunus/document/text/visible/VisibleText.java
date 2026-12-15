package org.libprunus.document.text.visible;

import java.util.ArrayDeque;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

public final class VisibleText {
    public static final String BLOCK_SEPARATOR = "\n\n";
    public static final String LINE_SEPARATOR = "\n";
    public static final String CELL_SEPARATOR = "\t";
    public static final String INLINE_SEPARATOR = " ";

    private static final String CHECKED_TASK = "☒";
    private static final String UNCHECKED_TASK = "☐";

    private final Consumer<String> target;
    private final ArrayDeque<Group> groups = new ArrayDeque<>();
    private int pendingSoftBreaks;
    private boolean inlineText;
    private boolean pendingSpace;

    public VisibleText(Consumer<String> target) {
        this.target = target;
        groups.push(new Group(null, ""));
    }

    /** The separator is written before the group's first text only when an earlier sibling already wrote text. */
    public void open(@Nullable Object owner, String separator) {
        groups.push(new Group(owner, separator));
    }

    public void close() {
        pendingSpace = false;
        groups.pop();
    }

    public @Nullable Object lastEmitted() {
        return groups.getFirst().lastEmitted;
    }

    public void boundary() {
        inlineText = false;
        pendingSoftBreaks = 0;
    }

    public boolean softBreak() {
        if (inlineText) pendingSoftBreaks++;
        return inlineText;
    }

    public boolean softBreakPending() {
        return pendingSoftBreaks > 0;
    }

    public void space() {
        pendingSpace = true;
    }

    public static String taskMarker(boolean checked) {
        return checked ? CHECKED_TASK : UNCHECKED_TASK;
    }

    public static String footnote(int number) {
        return "[^" + number + "]";
    }

    public void literal(String value) {
        if (value.isEmpty()) return;
        var ancestors = groups.descendingIterator();
        Group parent = ancestors.next();
        while (ancestors.hasNext()) {
            Group group = ancestors.next();
            if (!group.emitted) {
                if (parent.childEmitted && !group.separator.isEmpty()) target.accept(group.separator);
                group.emitted = true;
                parent.childEmitted = true;
                parent.lastEmitted = group.owner;
            }
            parent = group;
        }
        inlineText = true;
        if (pendingSpace) {
            target.accept(INLINE_SEPARATOR);
            pendingSpace = false;
        }
        for (; pendingSoftBreaks > 0; pendingSoftBreaks--) target.accept(INLINE_SEPARATOR);
        target.accept(value);
    }

    private static final class Group {
        final @Nullable Object owner;
        final String separator;
        boolean emitted;
        boolean childEmitted;

        @Nullable
        Object lastEmitted;

        Group(@Nullable Object owner, String separator) {
            this.owner = owner;
            this.separator = separator;
        }
    }
}
