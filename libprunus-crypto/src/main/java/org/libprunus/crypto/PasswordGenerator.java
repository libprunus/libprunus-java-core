package org.libprunus.crypto;

import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Set;

/** Generates random passwords over a fixed set of characters; immutable and safe to share between threads. */
public final class PasswordGenerator {
    static final int SECURITY_FLOOR_BITS = 128;
    static final int MAXIMUM_LENGTH = 128;

    private static final System.Logger LOGGER = System.getLogger(PasswordGenerator.class.getName());
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Options DEFAULT_OPTIONS = Options.builder().build();

    private enum Generation {
        CHARACTERS,
        HEXADECIMAL
    }

    private final Generation generation;
    private final char[] alphabet;
    private final int length;

    private PasswordGenerator(char[] alphabet, int length) {
        this.generation = Generation.CHARACTERS;
        this.alphabet = alphabet;
        this.length = length;
    }

    /** A generator of the shortest passwords that reach the fixed entropy floor. */
    public static PasswordGenerator shortest(Set<CharacterClass> classes, LookAlikes lookAlikes) {
        return shortest(classes, lookAlikes, DEFAULT_OPTIONS);
    }

    public static PasswordGenerator shortest(Set<CharacterClass> classes, LookAlikes lookAlikes, Options options) {
        Operation operation = Operation.SHORTEST;
        validateMaximumLength(options.maximumLength, operation);
        char[] alphabet = alphabetOf(classes, lookAlikes, operation);
        var entropy = new PasswordEntropy(BigInteger.valueOf(alphabet.length));
        int length = entropy.shortestLengthWithin(options.maximumLength);
        if (length == 0) {
            throw refused(Rule.MAXIMUM_LENGTH, operation, "The shortest password exceeds the selected maximum length");
        }
        return new PasswordGenerator(alphabet, length);
    }

    public static PasswordGenerator of(Set<CharacterClass> classes, LookAlikes lookAlikes, int length) {
        return of(classes, lookAlikes, length, DEFAULT_OPTIONS);
    }

    public static PasswordGenerator of(
            Set<CharacterClass> classes, LookAlikes lookAlikes, int length, Options options) {
        Operation operation = Operation.OF;
        validateMaximumLength(options.maximumLength, operation);
        char[] alphabet = alphabetOf(classes, lookAlikes, operation);
        if (length <= 0) {
            throw refused(
                    Rule.INVALID_LENGTH,
                    operation,
                    defaultMinimumLengthMessage(new PasswordEntropy(BigInteger.valueOf(alphabet.length))));
        }
        if (length > options.maximumLength) {
            throw refused(
                    Rule.MAXIMUM_LENGTH, operation, "A password has at most " + options.maximumLength + " characters");
        }
        var entropy = new PasswordEntropy(BigInteger.valueOf(alphabet.length));
        if (!entropy.reachesAt(length)) {
            throw refused(Rule.MINIMUM_ENTROPY, operation, defaultMinimumLengthMessage(entropy));
        }
        return new PasswordGenerator(alphabet, length);
    }

    private PasswordGenerator(Options options) {
        generation = Generation.HEXADECIMAL;
        length = 2 * Math.ceilDiv(SECURITY_FLOOR_BITS, Byte.SIZE);
        if (length > options.maximumLength) {
            throw refused(Rule.MAXIMUM_LENGTH, Operation.OF, "Hexadecimal password exceeds its length budget");
        }
        alphabet = "0123456789abcdef".toCharArray();
    }

    public static PasswordGenerator hexadecimal(Options options) {
        return new PasswordGenerator(options);
    }

    public SecretText generate() {
        return switch (generation) {
            case CHARACTERS -> characters();
            case HEXADECIMAL -> hexadecimal();
        };
    }

    private SecretText hexadecimal() {
        byte[] bytes = new byte[length / 2];
        try {
            RANDOM.nextBytes(bytes);
            char[] password = new char[length];
            for (int index = 0; index < bytes.length; index++) {
                int value = Byte.toUnsignedInt(bytes[index]);
                password[2 * index] = alphabet[value >>> 4];
                password[2 * index + 1] = alphabet[value & 15];
            }
            return SecretText.adopt(password);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private SecretText characters() {
        char[] password = new char[length];
        for (int index = 0; index < length; index++) {
            password[index] = alphabet[RANDOM.nextInt(alphabet.length)];
        }
        return SecretText.adopt(password);
    }

    private static char[] alphabetOf(Set<CharacterClass> classes, LookAlikes lookAlikes, Operation operation) {
        if (classes.isEmpty()) {
            throw refused(Rule.NO_CHARACTER_CLASSES, operation, "A password needs at least one character class");
        }
        char[] alphabet = alphabetOf(classes, lookAlikes);
        validateAlphabetSize(alphabet.length, operation);
        return alphabet;
    }

    private static char[] alphabetOf(Set<CharacterClass> classes, LookAlikes lookAlikes) {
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

    private static String defaultMinimumLengthMessage(PasswordEntropy entropy) {
        int minimumLength = entropy.shortestLengthWithin(SECURITY_FLOOR_BITS);
        return "A password over these characters needs at least " + minimumLength + " characters to reach "
                + SECURITY_FLOOR_BITS + " bits";
    }

    private static void validateAlphabetSize(int alphabetSize, Operation operation) {
        if (alphabetSize < 2) {
            throw refused(Rule.ALPHABET_TOO_SMALL, operation, "A password needs an alphabet of at least 2 characters");
        }
    }

    private static void validateMaximumLength(int maximumLength, Operation operation) {
        if (maximumLength <= 0) {
            throw refused(Rule.INVALID_MAXIMUM_LENGTH, operation, "The maximum password length must be positive");
        }
    }

    private static IllegalArgumentException refused(Rule rule, Operation operation, String message) {
        LOGGER.log(
                System.Logger.Level.DEBUG,
                "password generator refused: rule={0} operation={1}",
                rule.label,
                operation.label);
        return new IllegalArgumentException(message);
    }

    enum Operation {
        SHORTEST("shortest"),
        OF("of");

        private final String label;

        Operation(String label) {
            this.label = label;
        }
    }

    private enum Rule {
        NO_CHARACTER_CLASSES("no-character-classes"),
        ALPHABET_TOO_SMALL("alphabet-too-small"),
        INVALID_LENGTH("invalid-length"),
        INVALID_MAXIMUM_LENGTH("invalid-maximum-length"),
        MAXIMUM_LENGTH("maximum-length"),
        MINIMUM_ENTROPY("minimum-entropy");

        private final String label;

        Rule(String label) {
            this.label = label;
        }
    }

    public static final class Options {
        private final int maximumLength;

        private Options(Builder builder) {
            maximumLength = Math.min(builder.maximumLength, MAXIMUM_LENGTH);
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private int maximumLength = MAXIMUM_LENGTH;

            private Builder() {}

            public Builder maximumLength(int maximumLength) {
                this.maximumLength = maximumLength;
                return this;
            }

            public Options build() {
                return new Options(this);
            }
        }
    }
}
