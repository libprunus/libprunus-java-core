package org.libprunus.document.markdown;

import java.util.ArrayList;
import java.util.List;
import org.commonmark.node.Code;
import org.commonmark.node.Node;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownEmission.Mode;
import org.libprunus.document.markdown.MarkdownInsertions.At;
import org.libprunus.document.markdown.MarkdownLiteralProjection.Range;
import org.libprunus.document.markdown.MarkdownSource.Insertion;

final class MarkdownSourceCode {
    private MarkdownSourceCode() {}

    static String replace(
            MarkdownPlanBuilder builder, @Nullable MarkdownInsertionCursor insertions, Node node, String original) {
        if (insertions == null) {
            return original;
        }
        List<Insertion.Text> replacements = null;
        boolean inline = node instanceof Code;
        long size = original.length();
        Insertion insertion;
        while ((insertion = insertions.at(node)) != null) {
            At at = insertions.consume(insertion);
            if (!(insertion instanceof Insertion.Text text)
                    || text.text().indexOf('\r') >= 0
                    || inline && text.text().indexOf('\n') >= 0) {
                throw MarkdownPlanBuilder.misplaced(at.ordinal());
            }
            var range = MarkdownInsertions.range(at);
            size += (long) text.text().length() - (range.endExclusive() - range.start());
            if (size > Integer.MAX_VALUE || size == 0 && inline) {
                throw MarkdownPlanBuilder.misplaced(at.ordinal());
            }
            builder.coordinate(at);
            if (replacements == null) {
                replacements = new ArrayList<>();
            }
            replacements.add(text);
        }
        if (replacements == null) {
            return original;
        }
        builder.budget.reserve(size);
        StringBuilder literal = new StringBuilder((int) size);
        int offset = 0;
        for (Insertion.Text text : replacements) {
            var range = MarkdownInsertions.range(text.at());
            literal.append(original, offset, range.start()).append(text.text());
            offset = range.endExclusive();
        }
        return literal.append(original, offset, original.length()).toString();
    }

    static void inline(MarkdownPlanBuilder builder, String literal) {
        int width = longestRun(literal, '`') + 1;
        boolean pad = !literal.isEmpty()
                && (literal.startsWith("`")
                        || literal.endsWith("`")
                        || literal.startsWith(" ") && literal.endsWith(" ") && !literal.isBlank());
        builder.add(new MarkdownEmission.Repeated('`', width));
        if (pad) {
            builder.marker(" ");
        }
        builder.fragment(literal, Mode.CODE);
        if (pad) {
            builder.marker(" ");
        }
        builder.add(new MarkdownEmission.Repeated('`', width));
    }

    static void fenced(MarkdownPlanBuilder builder, String literal, @Nullable String info) {
        char fence = info != null && info.indexOf('`') >= 0 ? '~' : '`';
        int width = Math.max(MarkdownDepthSyntax.MINIMUM_FENCE, longestRun(literal, fence) + 1);
        builder.add(new MarkdownEmission.Repeated(fence, width));
        if (info != null && !info.isEmpty()) {
            builder.marker(" ");
            builder.fragment(info, Mode.TITLE);
        }
        builder.marker("\n");
        builder.fragment(literal, Mode.RAW);
        if (!literal.isEmpty() && !literal.endsWith("\n")) {
            builder.marker("\n");
        }
        builder.add(new MarkdownEmission.Repeated(fence, width));
    }

    static void indented(MarkdownPlanBuilder builder, String literal) {
        builder.add(MarkdownEmission.Indent.spaces(MarkdownDepthSyntax.CODE_INDENT));
        int end = literal.endsWith("\n") ? literal.length() - 1 : literal.length();
        builder.fragment(literal, new Range(0, end), Mode.RAW);
        if (end < literal.length()) builder.add(MarkdownVisible.HARD);
        builder.add(MarkdownEmission.Control.DEDENT);
    }

    static int longestRun(String value, char delimiter) {
        int longest = 0;
        int run = 0;
        for (int offset = 0; offset < value.length(); offset++) {
            run = value.charAt(offset) == delimiter ? run + 1 : 0;
            longest = Math.max(longest, run);
        }
        return longest;
    }
}
