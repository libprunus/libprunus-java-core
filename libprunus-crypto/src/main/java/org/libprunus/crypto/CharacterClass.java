package org.libprunus.crypto;

/** A kind of character a generated password may draw from. */
public enum CharacterClass {
    DIGITS("0123456789"),
    LOWERCASE("abcdefghijklmnopqrstuvwxyz"),
    UPPERCASE("ABCDEFGHIJKLMNOPQRSTUVWXYZ"),
    /** The punctuation characters {@code % + - . : = @ _}. */
    PUNCTUATION("%+-.:=@_");

    private final String characters;

    CharacterClass(String characters) {
        this.characters = characters;
    }

    String characters() {
        return characters;
    }
}
