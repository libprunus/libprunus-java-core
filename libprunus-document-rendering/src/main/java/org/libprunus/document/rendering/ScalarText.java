package org.libprunus.document.rendering;

import org.libprunus.core.annotation.NotApi;
import org.libprunus.json.JsonNumber;

@NotApi
public final class ScalarText {
    private ScalarText() {}

    public static String normalizeLines(String text) {
        int firstCarriageReturn = text.indexOf('\r');
        if (firstCarriageReturn < 0) {
            return text;
        }

        var normalized = new StringBuilder(text.length());
        normalized.append(text, 0, firstCarriageReturn);
        for (int index = firstCarriageReturn; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '\r') {
                normalized.append('\n');
                if (index + 1 < text.length() && text.charAt(index + 1) == '\n') {
                    index++;
                }
            } else {
                normalized.append(character);
            }
        }
        return normalized.toString();
    }

    public static String number(JsonNumber value) {
        return value.literal();
    }

    public static String bool(boolean value) {
        return Boolean.toString(value);
    }
}
