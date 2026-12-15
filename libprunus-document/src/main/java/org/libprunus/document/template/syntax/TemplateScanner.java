package org.libprunus.document.template.syntax;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.document.template.TemplateContract.TemplateSyntax;
import org.libprunus.document.template.TemplateRefusal;

public final class TemplateScanner {
    private static final String OPENING = "{{";
    private static final String CLOSING = "}}";
    static final int ESCAPED_OPENING_LENGTH = 1 + OPENING.length();
    private static final int MAXIMUM_NAME_LENGTH = 256;

    private TemplateScanner() {}

    public static TemplateScan scan(String text) {
        return scan(text, TemplateSyntax.SCALAR_LIST);
    }

    public static final class MarkerBudget {
        private int remaining;

        public MarkerBudget(int maximum) {
            remaining = maximum;
        }

        private boolean take() {
            if (remaining == 0) return false;
            remaining--;
            return true;
        }
    }

    public static TemplateScan scan(String text, TemplateSyntax syntax) {
        return scan(text, syntax, new MarkerBudget(text.length()));
    }

    public static TemplateScan scan(String text, TemplateSyntax syntax, MarkerBudget markers) {
        return new Scanner(text, syntax, markers, false).run();
    }

    @NotApi
    public static List<TemplateSegment.Marker> markers(String text) {
        return new Scanner(text, TemplateSyntax.SCALAR_LIST, new MarkerBudget(text.length()), true).markers();
    }

    public static boolean hasOpening(CharSequence region) {
        for (int index = 0; index < region.length(); index++) {
            if (escaped(region, index)) {
                index += ESCAPED_OPENING_LENGTH - 1;
            } else if (opens(region, index)) {
                return true;
            }
        }
        return false;
    }

    private static boolean opens(CharSequence text, int index) {
        return index + 1 < text.length() && text.charAt(index) == '{' && text.charAt(index + 1) == '{';
    }

    private static boolean escaped(CharSequence text, int index) {
        return text.charAt(index) == '\\' && opens(text, index + 1);
    }

    private static final class Scanner {
        private final String text;
        private final List<TemplateSegment> segments = new ArrayList<>();
        private final List<TemplateScan.Escape> escapes = new ArrayList<>();
        private final TemplateSyntax syntax;
        private final MarkerBudget markers;
        private final boolean lenient;
        private int index;
        private int literalStart;
        private int copiedUpTo;
        private @Nullable StringBuilder resolved;
        private TemplateSegment.Kind kind = TemplateSegment.Kind.TEXT;
        private int nameStart;
        private int nameEnd;

        private Scanner(String text, TemplateSyntax syntax, MarkerBudget markers, boolean lenient) {
            this.text = text;
            this.syntax = java.util.Objects.requireNonNull(syntax);
            this.markers = markers;
            this.lenient = lenient;
        }

        // A rejected opening is skipped and scanning resumes just past it. An unclosed opening ends the scan
        // because no later opening can find a closing either.
        private List<TemplateSegment.Marker> markers() {
            var found = new ArrayList<TemplateSegment.Marker>();
            while (index < text.length()) {
                if (escaped(text, index)) {
                    index += ESCAPED_OPENING_LENGTH;
                } else if (opens(text, index)) {
                    int markerStart = index;
                    TemplateScan stop = readMarker();
                    if (stop == null) {
                        found.add((TemplateSegment.Marker) segments.get(segments.size() - 1));
                        continue;
                    }
                    if (stop instanceof TemplateScan.Limited
                            || stop instanceof TemplateScan.Malformed malformed
                                    && malformed.reason() == TemplateRefusal.UNCLOSED_MARKER) {
                        break;
                    }
                    index = markerStart + OPENING.length();
                } else {
                    index++;
                }
            }
            return List.copyOf(found);
        }

        private TemplateScan run() {
            while (index < text.length()) {
                if (escaped(text, index)) {
                    resolveEscapedOpening();
                } else if (opens(text, index)) {
                    TemplateScan stop = readMarker();
                    if (stop != null) return stop;
                } else {
                    index++;
                }
            }
            flushLiteral(text.length());
            return new TemplateScan.Scanned(segments, new TemplateScan.Escapes(escapes));
        }

        private void resolveEscapedOpening() {
            if (resolved == null) {
                resolved = new StringBuilder();
            }
            resolved.append(text, copiedUpTo, index).append(OPENING);
            escapes.add(new TemplateScan.Escape(index));
            index += ESCAPED_OPENING_LENGTH;
            copiedUpTo = index;
        }

        private @Nullable TemplateScan readMarker() {
            int markerStart = index;
            flushLiteral(markerStart);
            int closing = text.indexOf(CLOSING, markerStart + OPENING.length());
            if (closing < 0) {
                return new TemplateScan.Malformed(
                        TemplateRefusal.UNCLOSED_MARKER, markerStart, segments, new TemplateScan.Escapes(escapes));
            }
            nameStart = markerStart + OPENING.length();
            nameEnd = closing;
            trimName();
            readKind();
            trimName();
            boolean listSuffix = syntax == TemplateSyntax.SCALAR_LIST
                    && nameEnd - nameStart >= 2
                    && text.startsWith("[]", nameEnd - 2);
            if (listSuffix) {
                nameEnd -= 2;
                trimName();
            }
            TemplateRefusal refusal = refusalOfName();
            if (refusal != null) {
                return new TemplateScan.Malformed(refusal, markerStart, segments, new TemplateScan.Escapes(escapes));
            }
            if (listSuffix) {
                if (kind != TemplateSegment.Kind.TEXT) {
                    return new TemplateScan.Malformed(
                            TemplateRefusal.RESERVED_LIST_SUFFIX,
                            markerStart,
                            segments,
                            new TemplateScan.Escapes(escapes));
                }
                kind = TemplateSegment.Kind.SCALAR_LIST;
            }
            if (!markers.take()) return new TemplateScan.Limited(segments, new TemplateScan.Escapes(escapes));
            index = closing + CLOSING.length();
            segments.add(new TemplateSegment.Marker(kind, text.substring(nameStart, nameEnd), markerStart, index));
            literalStart = index;
            copiedUpTo = index;
            resolved = null;
            return null;
        }

        private void flushLiteral(int end) {
            if (lenient || literalStart == end) {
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
            if (first == '?' && syntax == TemplateSyntax.SCALAR_LIST) {
                kind = TemplateSegment.Kind.PART_START;
            } else if (first == '#') {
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
            if (nameStart == nameEnd
                    || (syntax == TemplateSyntax.SCALAR_LIST
                            && text.charAt(nameStart) == '?'
                            && (nameEnd == nameStart + 1
                                    || text.charAt(nameStart + 1) == '='
                                    || text.charAt(nameEnd - 1) == '='))) {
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
