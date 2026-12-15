package org.libprunus.document.markdown;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.text.visible.VisibleText;

enum MarkdownVisible implements MarkdownEmission {
    BLOCK,
    DEFINITION,
    ITEM,
    END,
    HIDE,
    SHOW,
    SOFT,
    HARD,
    TAB,
    INLINE_START,
    INLINE_END,
    SPACE,
    CHECKED,
    UNCHECKED;

    @Override
    public void append(MarkdownEmission.Writer writer) {}

    static final class Projection {
        private final VisibleText visible;
        private final Map<String, Note> notes = new LinkedHashMap<>();
        private int hidden;

        Projection(Consumer<String> target) {
            visible = new VisibleText(target);
        }

        void read(MarkdownEmission emission, List<String> labels) {
            if (emission == HIDE) hidden++;
            else if (emission == SHOW) hidden--;
            else if (hidden == 0) {
                switch (emission) {
                    case MarkdownVisible event -> {
                        switch (event) {
                            case BLOCK, DEFINITION -> open(VisibleText.BLOCK_SEPARATOR);
                            case ITEM -> open(VisibleText.LINE_SEPARATOR);
                            case END -> {
                                visible.close();
                                visible.boundary();
                            }
                            case INLINE_START, INLINE_END -> visible.boundary();
                            case SOFT -> visible.softBreak();
                            case HARD -> visible.literal(VisibleText.LINE_SEPARATOR);
                            case SPACE -> visible.space();
                            case TAB -> visible.literal(VisibleText.CELL_SEPARATOR);
                            case CHECKED -> visible.literal(VisibleText.taskMarker(true));
                            case UNCHECKED -> visible.literal(VisibleText.taskMarker(false));
                            case HIDE, SHOW -> throw new AssertionError(event);
                        }
                    }
                    case MarkdownEmission.Fragment fragment -> {
                        if (fragment.sourceText()
                                && (fragment.mode() == MarkdownEmission.Mode.TEXT
                                        || fragment.mode() == MarkdownEmission.Mode.CODE
                                        || fragment.mode() == MarkdownEmission.Mode.RAW)) {
                            visible.literal(fragment.value()
                                    .substring(
                                            fragment.range().start(),
                                            fragment.range().endExclusive()));
                        }
                    }
                    case MarkdownEmission.IndentedCode code -> visible.literal(code.literal());
                    case MarkdownEmission.Footnote label -> {
                        var note =
                                notes.computeIfAbsent(labels.get(label.index()), ignored -> new Note(notes.size() + 1));
                        visible.literal(VisibleText.footnote(note.number));
                    }
                    default -> {}
                }
            }
        }

        private void open(String separator) {
            visible.open(null, separator);
            visible.boundary();
        }

        void definitions(List<MarkdownPart> parts) {
            if (notes.isEmpty()) return;
            for (var part : parts) {
                int start = part.bodyEnd();
                Note note = null;
                for (int index = start; index < part.emissions().size(); index++) {
                    var emission = part.emissions().get(index);
                    if (emission == DEFINITION) {
                        if (note != null) note.end = index;
                        start = index;
                        note = null;
                    } else if (emission instanceof MarkdownEmission.Footnote label) {
                        note = notes.get(part.labels().get(label.index()));
                        if (note != null) {
                            note.part = part;
                            note.start = start;
                            note.end = part.emissions().size();
                        }
                    }
                }
            }
            for (var note : notes.values()) {
                var part = note.part;
                if (part != null) part.project(this, note.start, note.end);
            }
        }

        private static final class Note {
            final int number;

            @Nullable
            MarkdownPart part;

            int start;
            int end;

            Note(int number) {
                this.number = number;
            }
        }
    }
}
