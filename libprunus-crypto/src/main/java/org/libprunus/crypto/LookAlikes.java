package org.libprunus.crypto;

/**
 * Whether a generated password keeps characters that are easily mistaken for one another in common fonts: l, I and 1;
 * O and 0; B and 8; G and 6.
 */
public enum LookAlikes {
    KEEP(""),
    EXCLUDE("lBGIO0168");

    private final String excluded;

    LookAlikes(String excluded) {
        this.excluded = excluded;
    }

    String excluded() {
        return excluded;
    }
}
