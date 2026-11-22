package org.libprunus.crypto

import static org.libprunus.crypto.CharacterClass.DIGITS
import static org.libprunus.crypto.CharacterClass.LOWERCASE
import static org.libprunus.crypto.CharacterClass.PUNCTUATION
import static org.libprunus.crypto.CharacterClass.UPPERCASE

import spock.lang.Specification

class CharacterClassSpec extends Specification {

    private static final int ALL_CLASSES_CHARACTER_COUNT = 70

    def "declares exactly DIGITS, LOWERCASE, UPPERCASE and PUNCTUATION, in that order"() {
        expect:
        CharacterClass.values().toList() == [DIGITS, LOWERCASE, UPPERCASE, PUNCTUATION]
    }

    def "#characterClass draws from exactly the characters #expected"() {
        expect:
        characterClass.characters() == expected

        where:
        characterClass || expected
        DIGITS         || "0123456789"
        LOWERCASE      || "abcdefghijklmnopqrstuvwxyz"
        UPPERCASE      || "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        PUNCTUATION    || "%+-.:=@_"
    }

    def "no character belongs to two classes so alphabet sizes add up"() {
        given:
        def allCharacters = CharacterClass.values().collect { it.characters() }.join()

        expect:
        !allCharacters.isEmpty()
        allCharacters.length() == ALL_CLASSES_CHARACTER_COUNT
        allCharacters.toList().toSet().size() == allCharacters.length()
    }
}
