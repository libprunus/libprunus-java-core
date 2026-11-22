package org.libprunus.crypto;

import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.Set;

/** Generates random passwords over a fixed set of characters; immutable and safe to share between threads. */
public final class PasswordGenerator {
    static final int SECURITY_FLOOR_BITS = 128;
    static final int MAXIMUM_LENGTH = 128;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final BigInteger COMBINATIONS_FLOOR = BigInteger.ONE.shiftLeft(SECURITY_FLOOR_BITS);

    private final char[] alphabet;
    private final int length;

    private PasswordGenerator(char[] alphabet, int length) {
        this.alphabet = alphabet;
        this.length = length;
    }

    /** A generator of the shortest passwords that reach the security floor over these characters. */
    public static PasswordGenerator shortest(Set<CharacterClass> classes, LookAlikes lookAlikes) {
        char[] alphabet = alphabetOf(classes, lookAlikes);
        return new PasswordGenerator(alphabet, minimumLength(alphabet.length));
    }

    public static PasswordGenerator of(Set<CharacterClass> classes, LookAlikes lookAlikes, int length) {
        char[] alphabet = alphabetOf(classes, lookAlikes);
        int minimum = minimumLength(alphabet.length);
        if (length < minimum) {
            throw new IllegalArgumentException("A password over these characters needs at least " + minimum
                    + " characters to reach " + SECURITY_FLOOR_BITS + " bits");
        }
        if (length > MAXIMUM_LENGTH) {
            throw new IllegalArgumentException("A password has at most " + MAXIMUM_LENGTH + " characters");
        }
        return new PasswordGenerator(alphabet, length);
    }

    public SecretText generate() {
        char[] password = new char[length];
        for (int index = 0; index < length; index++) {
            password[index] = alphabet[RANDOM.nextInt(alphabet.length)];
        }
        return SecretText.adopt(password);
    }

    private static char[] alphabetOf(Set<CharacterClass> classes, LookAlikes lookAlikes) {
        if (classes.isEmpty()) {
            throw new IllegalArgumentException("A password needs at least one character class");
        }
        String excluded = lookAlikes.excluded();
        StringBuilder alphabet = new StringBuilder();
        for (CharacterClass characterClass : CharacterClass.values()) {
            if (classes.contains(characterClass)) {
                for (char character : characterClass.characters().toCharArray()) {
                    if (excluded.indexOf(character) < 0) {
                        alphabet.append(character);
                    }
                }
            }
        }
        return alphabet.toString().toCharArray();
    }

    private static int minimumLength(int alphabetSize) {
        if (alphabetSize < 2) {
            throw new IllegalArgumentException("A password needs an alphabet of at least 2 characters");
        }
        BigInteger size = BigInteger.valueOf(alphabetSize);
        BigInteger combinations = BigInteger.ONE;
        int minimum = 0;
        while (combinations.compareTo(COMBINATIONS_FLOOR) < 0) {
            combinations = combinations.multiply(size);
            minimum++;
        }
        return minimum;
    }
}
