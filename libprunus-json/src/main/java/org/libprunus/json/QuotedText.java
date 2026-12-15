package org.libprunus.json;

import org.libprunus.json.JsonRefusal.Operation;

final class QuotedText {

    enum Part {
        END,
        UNESCAPED,
        ESCAPE,
        TOO_LONG
    }

    private String source = "";
    private int startIndex;
    private int endIndex;
    private int codePoints;
    private JsonEscape escape = JsonEscape.NONE;

    QuotedText() {}

    static void requireIJson(String text) {
        for (int index = 0; index < text.length(); ) {
            int codePoint = text.codePointAt(index);
            requireIJsonCodePoint(codePoint);
            index += Character.charCount(codePoint);
        }
    }

    void start(String source) {
        this.source = source;
        endIndex = 0;
    }

    Part advance(long remainingCodePoints, boolean checkCharacters) {
        startIndex = endIndex;
        codePoints = 0;
        if (endIndex == source.length()) {
            return Part.END;
        }
        while (endIndex < source.length()) {
            int codePoint = source.codePointAt(endIndex);
            JsonEscape nextEscape = JsonEscape.forCodePoint(codePoint);
            if (nextEscape != JsonEscape.NONE) {
                if (codePoints != 0) {
                    return Part.UNESCAPED;
                }
                escape = nextEscape;
                endIndex++;
                return Part.ESCAPE;
            }
            if (codePoints == remainingCodePoints) {
                return Part.TOO_LONG;
            }
            if (checkCharacters) {
                requireIJsonCodePoint(codePoint);
            }
            codePoints++;
            endIndex += Character.charCount(codePoint);
        }
        return Part.UNESCAPED;
    }

    String source() {
        return source;
    }

    int startIndex() {
        return startIndex;
    }

    int endIndex() {
        return endIndex;
    }

    int codePoints() {
        return codePoints;
    }

    int escapedCodePoint() {
        return source.charAt(startIndex);
    }

    JsonEscape escape() {
        return escape;
    }

    private static void requireIJsonCodePoint(int codePoint) {
        JsonUnicode.Fault fault = JsonUnicode.fault(codePoint);
        if (fault != null) {
            JsonRefusal.log(fault.kind().rule(), Operation.WRITE);
            throw new IllegalArgumentException("quoted text contains an invalid I-JSON character");
        }
    }
}
