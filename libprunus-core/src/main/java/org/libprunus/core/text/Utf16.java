package org.libprunus.core.text;

import org.libprunus.core.annotation.NotApi;

@NotApi
public final class Utf16 {

    private Utf16() {}

    public static boolean isScalar(int codePoint) {
        return Character.isValidCodePoint(codePoint)
                && (codePoint < Character.MIN_SURROGATE || codePoint > Character.MAX_SURROGATE);
    }

    public static boolean isWellFormed(char[] text) {
        for (int index = 0; index < text.length; ) {
            int scalar = Character.codePointAt(text, index);
            if (!isScalar(scalar)) {
                return false;
            }
            index += Character.charCount(scalar);
        }
        return true;
    }
}
