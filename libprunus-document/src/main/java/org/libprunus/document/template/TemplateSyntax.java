package org.libprunus.document.template;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

public final class TemplateSyntax {
    private static final String OPENING = "{{";
    private static final String CLOSING = "}}";
    private static final int ESCAPED_OPENING_LENGTH = 1 + OPENING.length();
    private static final int MAXIMUM_NAME_LENGTH = 256;

    private TemplateSyntax() {}

    public static TemplateScan scan(String text) {
        List<TemplateSegment> segments = new ArrayList<>();
        TemplateScan.Malformed malformed = scanInto(text, segments);
        return malformed == null ? new TemplateScan.Scanned(segments) : malformed;
    }

    static TemplateScan.@Nullable Malformed scanInto(String text, List<TemplateSegment> segments) {
        return new Scanner(text, segments).run();
    }

    private static final class Scanner {
        private final String text;
        private final List<TemplateSegment> segments;
        private int index;
        private int literalStart;
        private int copiedUpTo;
        private @Nullable StringBuilder resolved;
        private TemplateSegment.Kind kind = TemplateSegment.Kind.TEXT;
        private int nameStart;
        private int nameEnd;

        private Scanner(String text, List<TemplateSegment> segments) {
            this.text = text;
            this.segments = segments;
        }

        private TemplateScan.@Nullable Malformed run() {
            while (index < text.length()) {
                if (text.charAt(index) == '\\' && text.startsWith(OPENING, index + 1)) {
                    resolveEscapedOpening();
                } else if (text.startsWith(OPENING, index)) {
                    TemplateScan.Malformed fault = readMarker();
                    if (fault != null) {
                        return fault;
                    }
                } else {
                    index++;
                }
            }
            flushLiteral(text.length());
            return null;
        }

        private void resolveEscapedOpening() {
            if (resolved == null) {
                resolved = new StringBuilder();
            }
            resolved.append(text, copiedUpTo, index).append(OPENING);
            index += ESCAPED_OPENING_LENGTH;
            copiedUpTo = index;
        }

        private TemplateScan.@Nullable Malformed readMarker() {
            int markerStart = index;
            flushLiteral(markerStart);
            int closing = text.indexOf(CLOSING, markerStart + OPENING.length());
            if (closing < 0) {
                return new TemplateScan.Malformed(TemplateRefusal.UNCLOSED_MARKER, markerStart, segments);
            }
            nameStart = markerStart + OPENING.length();
            nameEnd = closing;
            trimName();
            readKind();
            trimName();
            TemplateRefusal refusal = refusalOfName();
            if (refusal != null) {
                return new TemplateScan.Malformed(refusal, markerStart, segments);
            }
            index = closing + CLOSING.length();
            segments.add(new TemplateSegment.Marker(kind, text.substring(nameStart, nameEnd), markerStart, index));
            literalStart = index;
            copiedUpTo = index;
            resolved = null;
            return null;
        }

        private void flushLiteral(int end) {
            if (literalStart == end) {
                return;
            }
            String literal = resolved == null
                    ? text.substring(copiedUpTo, end)
                    : resolved.append(text, copiedUpTo, end).toString();
            segments.add(new TemplateSegment.Literal(literal, literalStart, end));
        }

        private void readKind() {
            kind = TemplateSegment.Kind.TEXT;
            if (nameStart == nameEnd) {
                return;
            }
            char first = text.charAt(nameStart);
            if (first == '#') {
                kind = TemplateSegment.Kind.PART_START;
                nameStart++;
            } else if (first == '/') {
                kind = TemplateSegment.Kind.PART_END;
                nameStart++;
            }
        }

        private void trimName() {
            while (nameStart < nameEnd && text.charAt(nameStart) == ' ') {
                nameStart++;
            }
            while (nameEnd > nameStart && text.charAt(nameEnd - 1) == ' ') {
                nameEnd--;
            }
        }

        private @Nullable TemplateRefusal refusalOfName() {
            if (nameStart == nameEnd) {
                return TemplateRefusal.EMPTY_NAME;
            }
            if (nameEnd - nameStart > MAXIMUM_NAME_LENGTH) {
                return TemplateRefusal.NAME_TOO_LONG;
            }
            for (int position = nameStart; position < nameEnd; position++) {
                char character = text.charAt(position);
                if (character == '{' || character == '}' || Character.isISOControl(character)) {
                    return TemplateRefusal.INVALID_NAME_CHARACTER;
                }
            }
            return null;
        }
    }
}
