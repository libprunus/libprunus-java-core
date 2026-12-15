package org.libprunus.document.markdown;

import static org.libprunus.document.markdown.MarkdownDepthSyntax.ASCII_PUNCTUATION;

import java.util.List;
import org.commonmark.node.Code;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.jspecify.annotations.Nullable;

final class MarkdownLiteralProjection {
    private static final int MAXIMUM_ENTITY_BODY_LENGTH = 33;

    record Range(int start, int endExclusive) {}

    private enum ProjectionKind {
        TEXT,
        TABLE_TEXT,
        INLINE_CODE,
        TABLE_CODE,
        BLOCK_CODE
    }

    private final String source;
    private final String literal;
    private final ProjectionKind kind;
    private final List<SourceSpan> spans;
    private final int lastSpan;
    private int spanIndex;
    private int sourceOffset;
    private int spanEnd;
    private int literalOffset;

    private MarkdownLiteralProjection(String source, String literal, ProjectionKind kind, List<SourceSpan> spans) {
        this.source = source;
        this.literal = literal;
        this.kind = kind;
        this.spans = spans;
        lastSpan = spans.size() - 1;
        selectSpan();
    }

    static @Nullable MarkdownLiteralProjection create(String source, Node node, List<SourceSpan> spans, boolean table) {
        if (node instanceof Text text) {
            return new MarkdownLiteralProjection(
                    source, text.getLiteral(), table ? ProjectionKind.TABLE_TEXT : ProjectionKind.TEXT, spans);
        }
        if (node instanceof Code code && spans.size() == 1) {
            String literal = code.getLiteral();
            SourceSpan span = spans.getFirst();
            int start = span.getInputIndex();
            int end = start + span.getLength();
            int width = run(source, start, end, '`');
            if (width == 0 || end - start < 2 * width) {
                return null;
            }
            start += width;
            end -= width;
            if (end - start == literal.length() + 2 && source.charAt(start) == ' ' && source.charAt(end - 1) == ' ') {
                start++;
                end--;
            }
            if (start == end) {
                return null;
            }
            return new MarkdownLiteralProjection(
                    source,
                    literal,
                    table ? ProjectionKind.TABLE_CODE : ProjectionKind.INLINE_CODE,
                    List.of(span.subSpan(start - span.getInputIndex(), end - span.getInputIndex())));
        }
        if (node instanceof FencedCodeBlock code) {
            int count = spans.size();
            if (count < 2) {
                return null;
            }
            int closingFence = code.getClosingFenceLength() == null ? count : count - 1;
            return blockCode(source, code.getLiteral(), spans.subList(1, closingFence));
        }
        return node instanceof IndentedCodeBlock code ? blockCode(source, code.getLiteral(), spans) : null;
    }

    private static @Nullable MarkdownLiteralProjection blockCode(
            String source, String literal, List<SourceSpan> spans) {
        return spans.isEmpty()
                ? null
                : new MarkdownLiteralProjection(source, literal, ProjectionKind.BLOCK_CODE, spans);
    }

    int sourceAt(int offset) {
        var entities = new MarkdownEntities();
        while (literalOffset < offset) {
            if (sourceOffset == spanEnd && spanIndex < lastSpan) {
                spanIndex++;
                selectSpan();
            }
            if (sourceOffset == spanEnd || !step(entities)) break;
        }
        return sourceOffset;
    }

    int literalLength() {
        return literal.length();
    }

    int sourceEnd() {
        SourceSpan last = spans.getLast();
        return last.getInputIndex() + last.getLength();
    }

    @Nullable
    Range locate(int start, int endExclusive, MarkdownEntities entities) {
        int startInLiteral = seek(start, entities);
        if (startInLiteral < 0) {
            return null;
        }
        int endInLiteral = seek(endExclusive, entities);
        return endInLiteral < 0 ? null : new Range(startInLiteral, endInLiteral);
    }

    private int seek(int target, MarkdownEntities entities) {
        while (sourceOffset < target) {
            if (sourceOffset == spanEnd) {
                if (spanIndex == lastSpan) {
                    return -1;
                }
                if (kind == ProjectionKind.BLOCK_CODE) {
                    if (literalOffset >= literal.length() || literal.charAt(literalOffset++) != '\n') {
                        return -1;
                    }
                }
                spanIndex++;
                selectSpan();
            } else if (!step(entities)) {
                return -1;
            }
        }
        return sourceOffset == target ? literalOffset : -1;
    }

    private void selectSpan() {
        SourceSpan span = spans.get(spanIndex);
        sourceOffset = span.getInputIndex();
        spanEnd = sourceOffset + span.getLength();
        if (kind == ProjectionKind.BLOCK_CODE) {
            int sourceContent = firstNonSpace(source, sourceOffset, spanEnd);
            int literalEnd = literal.indexOf('\n', literalOffset);
            if (literalEnd < 0) {
                literalEnd = literal.length();
            }
            int removed = spanEnd - sourceOffset - (literalEnd - literalOffset);
            if (removed > 0 && sourceContent - sourceOffset >= removed) {
                sourceOffset += removed;
            }
        }
    }

    private boolean step(MarkdownEntities entities) {
        if (literalOffset >= literal.length()) {
            return false;
        }
        char unit = source.charAt(sourceOffset);
        if (kind == ProjectionKind.TABLE_CODE
                && unit == '\\'
                && sourceOffset + 1 < spanEnd
                && source.charAt(sourceOffset + 1) == '|') {
            return match("|", 2);
        }
        if ((kind == ProjectionKind.TEXT || kind == ProjectionKind.TABLE_TEXT) && sourceOffset + 1 < spanEnd) {
            if (unit == '\\' && ASCII_PUNCTUATION.indexOf(source.charAt(sourceOffset + 1)) >= 0) {
                if (kind == ProjectionKind.TABLE_TEXT
                        && source.charAt(sourceOffset + 1) == '\\'
                        && sourceOffset + 2 < spanEnd
                        && source.charAt(sourceOffset + 2) == '|') {
                    return match("|", 3);
                }
                if (literal.charAt(literalOffset) != source.charAt(sourceOffset + 1)) {
                    return false;
                }
                sourceOffset += 2;
                literalOffset++;
                return true;
            }
            if (unit == '&') {
                int end = sourceOffset + 1;
                while (end < spanEnd
                        && end - sourceOffset <= MAXIMUM_ENTITY_BODY_LENGTH
                        && (Character.isLetterOrDigit(source.charAt(end)) || source.charAt(end) == '#')) {
                    end++;
                }
                if (end < spanEnd && source.charAt(end) == ';') {
                    String entity = source.substring(sourceOffset, end + 1);
                    String decoded = entities.decode(entity);
                    if (decoded != null) {
                        return match(decoded, entity.length());
                    }
                }
            }
        }
        if (unit != literal.charAt(literalOffset)) {
            return false;
        }
        sourceOffset++;
        literalOffset++;
        return true;
    }

    private boolean match(String decoded, int width) {
        if (!literal.startsWith(decoded, literalOffset)) {
            return false;
        }
        sourceOffset += width;
        literalOffset += decoded.length();
        return true;
    }

    private static int run(String source, int start, int end, char value) {
        int after = start;
        while (after < end && source.charAt(after) == value) {
            after++;
        }
        return after - start;
    }

    private static int firstNonSpace(String source, int start, int end) {
        return start + run(source, start, end, ' ');
    }
}
