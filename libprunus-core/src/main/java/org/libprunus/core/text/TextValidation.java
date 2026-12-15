package org.libprunus.core.text;

public final class TextValidation {
    private static final String LINE_ENDINGS = "\r\n\u000b\f\u0085\u2028\u2029";
    public static final String SINGLE_LINE_PATTERN = singleLinePattern();

    public enum Lines {
        SINGLE,
        MULTIPLE
    }

    /** The first invalid UTF-16 offset, or -1 for accepted text. */
    public record Result(int problemOffset, boolean visible) {
        public boolean valid() {
            return problemOffset < 0;
        }
    }

    private TextValidation() {}

    public static Result check(String text, Lines lines) {
        boolean visible = false;
        int previous = -1;
        for (int index = 0; index < text.length(); ) {
            int scalar = text.codePointAt(index);
            int next = index + Character.charCount(scalar);
            if (isVisible(scalar)) {
                visible = true;
            } else if (LINE_ENDINGS.indexOf(scalar) >= 0 || scalar == '\t') {
                if (lines == Lines.SINGLE) {
                    return new Result(index, visible);
                }
                if (scalar == '\r' && next < text.length() && text.charAt(next) == '\n') {
                    next++;
                }
            } else if (scalar == 0x200c || scalar == 0x200d) {
                if (next == text.length()
                        || !isVisible(text.codePointAt(next))
                        || !(isVisible(previous)
                                || (scalar == 0x200d
                                        && previous == 0xfe0f
                                        && index > 1
                                        && Character.isEmoji(text.codePointBefore(index - 1))
                                        && Character.isEmoji(text.codePointAt(next))))) {
                    return new Result(index, visible);
                }
            } else if (isVariationSelector(scalar)) {
                if (!isVisible(previous)) {
                    return new Result(index, visible);
                }
            } else if (previous == 0x1f3f4 && isTag(scalar)) {
                while (next < text.length() && isTag(text.codePointAt(next))) {
                    next += Character.charCount(text.codePointAt(next));
                }
                if (next == text.length() || text.codePointAt(next) != 0xe007f) {
                    return new Result(index, visible);
                }
                next += Character.charCount(0xe007f);
            } else if (Character.isISOControl(scalar)
                    || Character.getType(scalar) == Character.FORMAT
                    || isDefaultIgnorable(scalar)
                    || !Utf16.isScalar(scalar)) {
                return new Result(index, visible);
            }
            previous = scalar;
            index = next;
        }
        return new Result(-1, visible);
    }

    private static boolean isTag(int scalar) {
        return scalar >= 0xe0020 && scalar <= 0xe007e;
    }

    private static boolean isVariationSelector(int scalar) {
        return scalar >= 0xfe00 && scalar <= 0xfe0f
                || scalar >= 0xe0100 && scalar <= 0xe01ef
                || scalar >= 0x180b && scalar <= 0x180d
                || scalar == 0x180f;
    }

    private static boolean isVisible(int scalar) {
        return switch (Character.getType(scalar)) {
            case Character.UPPERCASE_LETTER,
                    Character.LOWERCASE_LETTER,
                    Character.TITLECASE_LETTER,
                    Character.MODIFIER_LETTER,
                    Character.OTHER_LETTER,
                    Character.NON_SPACING_MARK,
                    Character.COMBINING_SPACING_MARK,
                    Character.ENCLOSING_MARK,
                    Character.DECIMAL_DIGIT_NUMBER,
                    Character.LETTER_NUMBER,
                    Character.OTHER_NUMBER,
                    Character.CONNECTOR_PUNCTUATION,
                    Character.DASH_PUNCTUATION,
                    Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION,
                    Character.INITIAL_QUOTE_PUNCTUATION,
                    Character.FINAL_QUOTE_PUNCTUATION,
                    Character.OTHER_PUNCTUATION,
                    Character.MATH_SYMBOL,
                    Character.CURRENCY_SYMBOL,
                    Character.MODIFIER_SYMBOL,
                    Character.OTHER_SYMBOL -> !isDefaultIgnorable(scalar);
            default -> false;
        };
    }

    // Unicode 16.0.0 DerivedCoreProperties.txt, Default_Ignorable_Code_Point.
    private static boolean isDefaultIgnorable(int scalar) {
        return switch (scalar) {
            case 0x00ad, 0x034f, 0x061c, 0x115f, 0x1160, 0x17b4, 0x17b5, 0x3164, 0xfeff, 0xffa0 -> true;
            default ->
                scalar >= 0x180b && scalar <= 0x180f
                        || scalar >= 0x200b && scalar <= 0x200f
                        || scalar >= 0x202a && scalar <= 0x202e
                        || scalar >= 0x2060 && scalar <= 0x206f
                        || scalar >= 0xfe00 && scalar <= 0xfe0f
                        || scalar >= 0xfff0 && scalar <= 0xfff8
                        || scalar >= 0x1bca0 && scalar <= 0x1bca3
                        || scalar >= 0x1d173 && scalar <= 0x1d17a
                        || scalar >= 0xe0000 && scalar <= 0xe0fff;
        };
    }

    private static String singleLinePattern() {
        StringBuilder pattern = new StringBuilder("^[^");
        for (int index = 0; index < LINE_ENDINGS.length(); index++) {
            pattern.append("\\u").append(java.util.HexFormat.of().toHexDigits(LINE_ENDINGS.charAt(index)));
        }
        return pattern.append("]*(?![\\s\\S])").toString();
    }
}
