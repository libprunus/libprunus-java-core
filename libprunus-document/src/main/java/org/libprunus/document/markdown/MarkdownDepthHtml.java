package org.libprunus.document.markdown;

import static org.libprunus.document.markdown.MarkdownDepthSyntax.digit;
import static org.libprunus.document.markdown.MarkdownDepthSyntax.regexSpace;

import org.libprunus.document.markdown.MarkdownDepthSyntax.LineView;

final class MarkdownDepthHtml {
    private static final String[] RAW_TAGS = {"script", "pre", "style", "textarea"};
    private static final String[] BLOCK_TAGS = {
        "address",
        "article",
        "aside",
        "base",
        "basefont",
        "blockquote",
        "body",
        "caption",
        "center",
        "col",
        "colgroup",
        "dd",
        "details",
        "dialog",
        "dir",
        "div",
        "dl",
        "dt",
        "fieldset",
        "figcaption",
        "figure",
        "footer",
        "form",
        "frame",
        "frameset",
        "h1",
        "h2",
        "h3",
        "h4",
        "h5",
        "h6",
        "head",
        "header",
        "hr",
        "html",
        "iframe",
        "legend",
        "li",
        "link",
        "main",
        "menu",
        "menuitem",
        "nav",
        "noframes",
        "ol",
        "optgroup",
        "option",
        "p",
        "param",
        "search",
        "section",
        "summary",
        "table",
        "tbody",
        "td",
        "tfoot",
        "th",
        "thead",
        "title",
        "tr",
        "track",
        "ul"
    };

    enum Html {
        NONE,
        RAW,
        COMMENT,
        PROCESSING_INSTRUCTION,
        DECLARATION,
        CHARACTER_DATA,
        BLOCK_TAG,
        COMPLETE_TAG;

        boolean endsOnBlank() {
            return this == BLOCK_TAG || this == COMPLETE_TAG;
        }
    }

    private final LineView line;

    MarkdownDepthHtml(LineView line) {
        this.line = line;
    }

    Html html(boolean allowsCompleteTag) {
        if (line.indented() || line.first() != '<') {
            return Html.NONE;
        }
        int nonSpace = line.nonSpace();
        int end = line.end();
        if (literal(nonSpace, "<!--", false)) {
            return Html.COMMENT;
        }
        if (literal(nonSpace, "<?", false)) {
            return Html.PROCESSING_INSTRUCTION;
        }
        if (literal(nonSpace, "<![CDATA[", false)) {
            return Html.CHARACTER_DATA;
        }
        if (literal(nonSpace, "<!", false) && nonSpace + 2 < end && letter(line.readUnit(nonSpace + 2))) {
            return Html.DECLARATION;
        }

        int name = nonSpace + 1;
        boolean closing = name < end && line.readUnit(name) == '/';
        if (closing) {
            name++;
        }
        int after = tagNameEnd(name);
        if (after == name) {
            return Html.NONE;
        }
        char following = after == end ? 0 : line.readUnit(after);
        boolean boundary = regexEnd(after) || regexSpace(following) || following == '>';
        if (!closing && boundary && tagIn(RAW_TAGS, name, after)) {
            return Html.RAW;
        }
        if ((boundary || following == '/' && literal(after + 1, ">", false)) && tagIn(BLOCK_TAGS, name, after)) {
            return Html.BLOCK_TAG;
        }
        return allowsCompleteTag && completeTag(after, closing) ? Html.COMPLETE_TAG : Html.NONE;
    }

    boolean closesHtml(Html html) {
        return switch (html) {
            case NONE, BLOCK_TAG, COMPLETE_TAG -> false;
            case COMMENT -> contains("-->");
            case PROCESSING_INSTRUCTION -> contains("?>");
            case DECLARATION -> line.find(line.contentStart(), '>') < line.end();
            case CHARACTER_DATA -> contains("]]>");
            case RAW -> closesRawTag();
        };
    }

    private boolean closesRawTag() {
        int end = line.end();
        for (int position = line.contentStart(); position < end; position++) {
            if (!literal(position, "</", false)) {
                continue;
            }
            for (String tag : RAW_TAGS) {
                int after = position + 2 + tag.length();
                if (after < end && literal(position + 2, tag, true) && line.readUnit(after) == '>') {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean completeTag(int afterName, boolean closing) {
        int end = line.end();
        int position = afterName;
        while (position < end) {
            int afterSpace = line.afterRegexSpace(position);
            if (afterSpace == end) {
                return false;
            }
            char unit = line.readUnit(afterSpace);
            if (unit == '>' || !closing && unit == '/' && literal(afterSpace + 1, ">", false)) {
                return regexEnd(line.afterRegexSpace(afterSpace + (unit == '>' ? 1 : 2)));
            }
            if (closing || afterSpace == position || !attributeStart(unit)) {
                return false;
            }
            position = afterSpace + 1;
            while (position < end && attributePart(line.readUnit(position))) {
                position++;
            }
            int equals = line.afterRegexSpace(position);
            if (equals < end && line.readUnit(equals) == '=') {
                position = attributeValueEnd(line.afterRegexSpace(equals + 1));
                if (position < 0) {
                    return false;
                }
            }
        }
        return false;
    }

    private int attributeValueEnd(int start) {
        int end = line.end();
        if (start == end) {
            return -1;
        }
        char opener = line.readUnit(start);
        if (opener == '\'' || opener == '"') {
            int after = line.find(start + 1, opener);
            return after == end ? -1 : after + 1;
        }
        int position = start;
        while (position < end) {
            char unit = line.readUnit(position);
            if (unit <= ' '
                    || unit == '"'
                    || unit == '\''
                    || unit == '='
                    || unit == '<'
                    || unit == '>'
                    || unit == '`') {
                break;
            }
            position++;
        }
        return position == start ? -1 : position;
    }

    private int tagNameEnd(int start) {
        int end = line.end();
        if (start == end || !letter(line.readUnit(start))) {
            return start;
        }
        int position = start + 1;
        while (position < end) {
            char unit = line.readUnit(position);
            if (!letter(unit) && !digit(unit) && unit != '-') {
                break;
            }
            position++;
        }
        return position;
    }

    private boolean tagIn(String[] tags, int start, int after) {
        for (String tag : tags) {
            if (tag.length() == after - start && literal(start, tag, true)) {
                return true;
            }
        }
        return false;
    }

    private boolean contains(String value) {
        int lastStart = line.end() - value.length();
        for (int position = line.contentStart(); position <= lastStart; position++) {
            if (literal(position, value, false)) {
                return true;
            }
        }
        return false;
    }

    private boolean literal(int start, String value, boolean ignoreCase) {
        if (start > line.end() - value.length()) {
            return false;
        }
        for (int offset = 0; offset < value.length(); offset++) {
            char unit = line.readUnit(start + offset);
            if (ignoreCase && unit >= 'A' && unit <= 'Z') {
                unit += 'a' - 'A';
            }
            if (unit != value.charAt(offset)) {
                return false;
            }
        }
        return true;
    }

    private boolean regexEnd(int position) {
        int end = line.end();
        if (position == end) {
            return true;
        }
        if (position != end - 1) {
            return false;
        }
        return switch (line.readUnit(position)) {
            case '\u0085', '\u2028', '\u2029' -> true;
            default -> false;
        };
    }

    private static boolean letter(char unit) {
        return unit >= 'a' && unit <= 'z' || unit >= 'A' && unit <= 'Z';
    }

    private static boolean attributeStart(char unit) {
        return letter(unit) || unit == '_' || unit == ':';
    }

    private static boolean attributePart(char unit) {
        return attributeStart(unit) || digit(unit) || unit == '.' || unit == '-';
    }
}
