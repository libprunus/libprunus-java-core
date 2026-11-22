package org.libprunus.crypto;

import java.util.Arrays;

/** A secret that never becomes a {@link String}. One owner uses it at a time. */
public final class SecretText implements AutoCloseable {
    private static final String CLOSED_MESSAGE = "The secret text has been closed";
    private static final String REDACTED_TEXT = "SecretText[redacted]";

    /** Uses the secret's characters without keeping a reference to them past the call. */
    @FunctionalInterface
    public interface Reveal<R, X extends Exception> {
        R apply(char[] characters) throws X;
    }

    private enum State {
        OPEN,
        CLOSED
    }

    private final char[] characters;
    private State state = State.OPEN;

    private SecretText(char[] characters) {
        this.characters = characters;
    }

    /** Takes ownership of the array without copying it; the caller must not use it afterwards. */
    public static SecretText adopt(char[] characters) {
        return new SecretText(characters);
    }

    public <R, X extends Exception> R reveal(Reveal<R, X> use) throws X {
        return use.apply(openCharacters());
    }

    /** The number of Unicode code points. */
    public int length() {
        char[] openCharacters = openCharacters();
        return Character.codePointCount(openCharacters, 0, openCharacters.length);
    }

    @Override
    public void close() {
        Arrays.fill(characters, '\0');
        state = State.CLOSED;
    }

    @Override
    public String toString() {
        return REDACTED_TEXT;
    }

    private char[] openCharacters() {
        return switch (state) {
            case OPEN -> characters;
            case CLOSED -> throw new IllegalStateException(CLOSED_MESSAGE);
        };
    }
}
