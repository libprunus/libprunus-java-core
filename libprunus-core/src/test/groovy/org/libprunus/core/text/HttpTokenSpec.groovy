package org.libprunus.core.text

import spock.lang.Specification

class HttpTokenSpec extends Specification {
    private static final int TOKEN_CHARACTER_COUNT = 77
    private static final String TOKEN_CHARACTERS =
            'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!#$%&*+-.^_`|~' + "'"

    def "isTokenCharacter accepts exactly the HTTP token alphabet across all UTF-16 code units"() {
        given:
        Set<Integer> expected = TOKEN_CHARACTERS.chars().toArray().toSet()

        when:
        Set<Integer> accepted = (0..((int) Character.MAX_VALUE)).findAll { codeUnit ->
            HttpToken.isTokenCharacter((char) codeUnit)
        }.toSet()

        then:
        !expected.isEmpty()
        !accepted.isEmpty()
        expected.size() == TOKEN_CHARACTER_COUNT
        accepted.size() == expected.size()
        accepted == expected
    }
}
