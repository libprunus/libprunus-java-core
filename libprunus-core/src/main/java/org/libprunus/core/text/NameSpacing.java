package org.libprunus.core.text;

public final class NameSpacing {
    public enum Result {
        VALID,
        INVALID_TEXT,
        INVALID_SPACING,
        NO_VISIBLE_CONTENT
    }

    private NameSpacing() {}

    public static Result check(String name) {
        TextValidation.Result text = TextValidation.check(name, TextValidation.Lines.SINGLE);
        if (!text.valid()) {
            return Result.INVALID_TEXT;
        }
        if (!text.visible()) {
            return Result.NO_VISIBLE_CONTENT;
        }
        boolean afterSpace = true;
        for (int index = 0; index < name.length(); ) {
            int scalar = name.codePointAt(index);
            if (Character.isSpaceChar(scalar)) {
                if (scalar != ' ' || afterSpace) {
                    return Result.INVALID_SPACING;
                }
                afterSpace = true;
            } else {
                afterSpace = false;
            }
            index += Character.charCount(scalar);
        }
        return afterSpace ? Result.INVALID_SPACING : Result.VALID;
    }
}
