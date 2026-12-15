package org.libprunus.document.markdown;

import static org.libprunus.document.markdown.MarkdownDepthSyntax.ASCII_PUNCTUATION;

import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.commonmark.text.Characters;

final class MarkdownDepthInline {
    private static final int EXTENSION_WRAPPER_ALLOWANCE = 1;
    // This deliberately under-approximates explicit links removed before autolink counting.
    private static final Pattern EXPLICIT_LINK =
            Pattern.compile("(?<![!\\\\])\\[[^\\[\\]`\\\\<>]*+\\]\\([^\\s\\p{Cntrl}()<>\\\\]*+\\)" + "|(?<!\\\\)"
                    + MarkdownAutolinks.ANGLE_ADDRESS);
    private static final Pattern TEXT_ESCAPE = Pattern.compile("\\\\([" + Pattern.quote(ASCII_PUNCTUATION) + "])"
            + "|&(#(?:[0-9]{1,7}|[xX][0-9a-fA-F]{1,6})|colon|commat|period|sol);");

    record Depth(long openers, boolean autolink) {
        static final Depth EMPTY = new Depth(0, false);

        long total() {
            return openers + (autolink ? EXTENSION_WRAPPER_ALLOWANCE : 0);
        }
    }

    private final MarkdownDepthSyntax syntax;
    private final long firstExcessDepth;
    private boolean exceeded;

    MarkdownDepthInline(MarkdownDepthSyntax syntax, int maximumNesting) {
        this.syntax = syntax;
        firstExcessDepth = (long) maximumNesting + 1;
    }

    long measure(int start, int end, long depth) {
        return Math.min(
                firstExcessDepth, measure(start, end, new Depth(depth, false)).total());
    }

    Depth measure(int start, int end, Depth depth) {
        if (start >= end || depth.total() >= firstExcessDepth) return depth;
        long measured = depth.openers();
        boolean autolinkMarker = false;
        char delimiter = 0;
        int delimiterCount = 0;
        for (int position = start; position < end && measured < firstExcessDepth; position++) {
            char unit = syntax.readUnit(position);
            if (delimiterCount != 0 && unit != delimiter) {
                if (!Characters.isWhitespaceCodePoint(unit))
                    measured += delimiter == '~' ? Math.min(delimiterCount, 2) : delimiterCount;
                delimiterCount = 0;
            }
            switch (unit) {
                case '[' -> measured++;
                case '*', '_', '~' -> {
                    delimiter = unit;
                    delimiterCount++;
                }
                case '.', ':', '@', '&' -> autolinkMarker = true;
                default -> {}
            }
        }
        if (measured >= firstExcessDepth) return new Depth(firstExcessDepth, false);
        return new Depth(measured, depth.autolink() || autolinkMarker && hasAutolinkShape(start, end));
    }

    private boolean hasAutolinkShape(int start, int end) {
        StringBuilder source = new StringBuilder(end - start);
        for (int position = start; position < end; position++) {
            source.append(syntax.readUnit(position));
        }

        String text = EXPLICIT_LINK.matcher(source).replaceAll(" ");
        text = TEXT_ESCAPE.matcher(text).replaceAll(match -> Matcher.quoteReplacement(decodeEscape(match)));
        return MarkdownAutolinks.firstExtensionOffset(text) >= 0;
    }

    private static String decodeEscape(MatchResult match) {
        String escaped = match.group(1);
        if (escaped != null) {
            return escaped;
        }

        String entity = match.group(2);
        return switch (entity) {
            case "colon" -> ":";
            case "commat" -> "@";
            case "period" -> ".";
            case "sol" -> "/";
            default -> {
                boolean hexadecimal = entity.charAt(1) == 'x' || entity.charAt(1) == 'X';
                int codePoint = Integer.parseInt(entity.substring(hexadecimal ? 2 : 1), hexadecimal ? 16 : 10);
                yield codePoint == 0
                                || !Character.isValidCodePoint(codePoint)
                                || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE
                        ? "\uFFFD"
                        : Character.toString(codePoint);
            }
        };
    }

    void complete(Depth depth) {
        complete(depth.total());
    }

    void complete(long depth) {
        exceeded |= depth >= firstExcessDepth;
    }

    boolean exceeded() {
        return exceeded;
    }
}
