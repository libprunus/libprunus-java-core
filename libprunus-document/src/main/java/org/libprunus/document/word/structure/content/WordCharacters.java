package org.libprunus.document.word.structure.content;

public final class WordCharacters {
    private WordCharacters() {}

    public static boolean isStorable(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isHighSurrogate(character)
                    && index + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(index + 1))) {
                index++;
            } else if (!isStorableCharacter(character)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isStorableCharacter(char character) {
        return character == '\t'
                || character == '\n'
                || character == '\r'
                || (character >= 0x20 && character <= 0xD7FF)
                || (character >= 0xE000 && character <= 0xFFFD);
    }
}
