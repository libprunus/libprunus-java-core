package org.libprunus.document.markdown;

import static org.libprunus.document.markdown.MarkdownDepthSyntax.ASCII_PUNCTUATION;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

sealed interface MarkdownEmission
        permits MarkdownEmission.Fragment,
                MarkdownEmission.BlockStart,
                MarkdownEmission.Footnote,
                MarkdownEmission.IndentedCode,
                MarkdownEmission.Repeated,
                MarkdownEmission.ListNumber,
                MarkdownEmission.Indent,
                MarkdownEmission.Control,
                MarkdownVisible {
    void append(Writer writer);

    enum Mode {
        RAW,
        TEXT,
        HTML,
        DESTINATION,
        TITLE,
        CODE
    }

    record Fragment(String value, MarkdownLiteralProjection.Range range, Mode mode, boolean sourceText)
            implements MarkdownEmission {
        @Override
        public void append(Writer writer) {
            int start = range.start();
            int end = range.endExclusive();
            if (mode == Mode.RAW) {
                writer.append(value.substring(start, end));
                return;
            }
            if (mode == Mode.TEXT) {
                while (start < end && value.charAt(end - 1) == ' ') {
                    end--;
                }
            }
            StringBuilder escaped = null;
            boolean leading = writer.lineStart;
            for (int index = start; index < end; index++) {
                char unit = value.charAt(index);
                String replacement = replacement(unit, writer.table, mode);
                if (mode == Mode.TEXT && unit == ' ' && leading) {
                    replacement = "&#32;";
                }
                if (replacement != null) {
                    if (escaped == null) {
                        escaped = new StringBuilder(end - start).append(value, start, index);
                    }
                    escaped.append(replacement);
                } else if (escaped != null) {
                    escaped.append(unit);
                }
                if (unit != ' ') {
                    leading = unit == '\n';
                }
            }
            if (start < end) {
                writer.append(escaped == null ? value.substring(start, end) : escaped.toString());
            }
            if (mode == Mode.TEXT) {
                writer.pendingSpaces += range.endExclusive() - end;
            }
        }

        private static @Nullable String replacement(char unit, boolean table, Mode mode) {
            return switch (mode) {
                case TEXT ->
                    switch (unit) {
                        case '\t' -> "&#9;";
                        case '\r' -> "&#13;";
                        case '\n' -> "\\\n";
                        case '\uFEFF' -> "&#65279;";
                        default -> ASCII_PUNCTUATION.indexOf(unit) >= 0 ? "\\" + unit : null;
                    };
                case HTML ->
                    switch (unit) {
                        case '<' -> "&lt;";
                        case '>' -> "&gt;";
                        case '&' -> "&amp;";
                        case ' ' -> "&#32;";
                        case '\t' -> "&#9;";
                        case '\n' -> "&#10;";
                        case '\r' -> "&#13;";
                        case '|' -> table ? "&#124;" : null;
                        default ->
                            unit != '.'
                                            && unit != ':'
                                            && unit != '@'
                                            && unit != '/'
                                            && ASCII_PUNCTUATION.indexOf(unit) >= 0
                                    ? "\\" + unit
                                    : null;
                    };
                case DESTINATION, TITLE ->
                    switch (unit) {
                        case '&' -> "&amp;";
                        case '<' -> "&lt;";
                        case '>' -> "&gt;";
                        case '\n' -> "&#10;";
                        case '\r' -> "&#13;";
                        case '|' -> table ? "&#124;" : null;
                        case '"' -> mode == Mode.TITLE ? "&quot;" : null;
                        case '\\' -> "\\\\";
                        default -> null;
                    };
                case CODE -> unit == '|' && table ? "\\|" : null;
                case RAW -> null;
            };
        }
    }

    enum ListMarker {
        NONE(""),
        DASH("-"),
        PLUS("+"),
        PERIOD("."),
        PARENTHESIS(")");

        final String spelling;

        ListMarker(String spelling) {
            this.spelling = spelling;
        }
    }

    enum BlockStart implements MarkdownEmission {
        OTHER,
        BULLET,
        ORDERED,
        INDENTED;

        ListMarker markerAfter(ListMarker previous) {
            return switch (this) {
                case BULLET -> previous == ListMarker.DASH ? ListMarker.PLUS : ListMarker.DASH;
                case ORDERED -> previous == ListMarker.PERIOD ? ListMarker.PARENTHESIS : ListMarker.PERIOD;
                case OTHER, INDENTED -> ListMarker.NONE;
            };
        }

        boolean requiresFenceBeforeCode() {
            return this == BULLET || this == ORDERED || this == INDENTED;
        }

        @Override
        public void append(Writer writer) {
            writer.fenceCode = writer.block.requiresFenceBeforeCode();
            writer.marker = markerAfter(writer.marker);
            writer.block = this;
        }
    }

    record Footnote(int index) implements MarkdownEmission {
        @Override
        public void append(Writer writer) {
            writer.append(writer.labels.get(index));
        }
    }

    record IndentedCode(String literal, Repeated fence) implements MarkdownEmission {
        static IndentedCode of(String literal) {
            return new IndentedCode(
                    literal,
                    new Repeated(
                            '`',
                            Math.max(
                                    MarkdownDepthSyntax.MINIMUM_FENCE,
                                    MarkdownSourceCode.longestRun(literal, '`') + 1)));
        }

        @Override
        public void append(Writer writer) {
            if (writer.fenceCode) {
                fence.append(writer);
                writer.append("\n");
                writer.append(literal);
                if (!literal.endsWith("\n") && !literal.isEmpty()) {
                    writer.append("\n");
                }
                fence.append(writer);
            } else {
                Indent.spaces(MarkdownDepthSyntax.CODE_INDENT).append(writer);
                writer.append(literal.endsWith("\n") ? literal.substring(0, literal.length() - 1) : literal);
                Control.DEDENT.append(writer);
            }
        }
    }

    record Repeated(char unit, int count) implements MarkdownEmission {
        @Override
        public void append(Writer writer) {
            writer.append(String.valueOf(unit).repeat(count));
        }
    }

    record ListNumber(int number) implements MarkdownEmission {
        @Override
        public void append(Writer writer) {
            writer.append(Integer.toString(number));
        }
    }

    record Indent(String continuation) implements MarkdownEmission {
        private static final Indent[] SPACES = IntStream.rangeClosed(
                        0, MarkdownDepthSyntax.decimalDigits(Integer.MAX_VALUE) + 2)
                .mapToObj(count -> new Indent(" ".repeat(count)))
                .toArray(Indent[]::new);

        static Indent spaces(int count) {
            return SPACES[count];
        }

        @Override
        public void append(Writer writer) {
            writer.prefixes.add(continuation);
        }
    }

    enum Control implements MarkdownEmission {
        LIST_MARKER,
        DEDENT,
        ENTER_TABLE,
        LEAVE_TABLE;

        @Override
        public void append(Writer writer) {
            switch (this) {
                case LIST_MARKER -> writer.append(writer.marker.spelling);
                case DEDENT -> {
                    writer.flushSpaces(true);
                    writer.prefixes.removeLast();
                }
                case ENTER_TABLE -> writer.table = true;
                case LEAVE_TABLE -> writer.table = false;
            }
        }
    }

    final class Writer {
        private final Consumer<String> fragments;
        private final List<String> prefixes = new ArrayList<>();
        private BlockStart block = BlockStart.OTHER;
        private ListMarker marker = ListMarker.NONE;
        private boolean fenceCode;
        private List<String> labels = List.of();

        void labels(List<String> labels) {
            this.labels = labels;
        }

        private boolean lineStart = true;
        private boolean table;
        private int pendingSpaces;

        Writer(Consumer<String> fragments) {
            this.fragments = fragments;
        }

        void append(String fragment) {
            if (!fragment.isEmpty()) {
                flushSpaces(lineStart
                        || fragment.startsWith("\n")
                        || fragment.startsWith("\\\n")
                        || fragment.startsWith("*")
                        || fragment.startsWith("_")
                        || fragment.startsWith("~"));
                write(fragment);
            }
        }

        void finish() {
            flushSpaces(true);
        }

        private void flushSpaces(boolean escaped) {
            if (pendingSpaces != 0) {
                write((escaped ? "&#32;" : " ").repeat(pendingSpaces));
                pendingSpaces = 0;
            }
        }

        private void write(String fragment) {
            if (prefixes.isEmpty()) {
                if (!fragment.isEmpty()) {
                    fragments.accept(fragment);
                    lineStart = fragment.endsWith("\n");
                }
                return;
            }
            for (int start = 0; start < fragment.length(); ) {
                int newline = fragment.indexOf('\n', start);
                int end = newline < 0 ? fragment.length() : newline + 1;
                if (lineStart) {
                    prefixes.forEach(fragments);
                }
                fragments.accept(fragment.substring(start, end));
                start = end;
                lineStart = newline >= 0;
            }
        }
    }
}
