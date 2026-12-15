package org.libprunus.json

import java.util.regex.Pattern
import spock.lang.Specification

class JsonNumberSpellingAlgorithmSpec extends Specification {

    private static final Pattern RFC_8259_NUMBER = Pattern.compile('-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?')
    private static final List<String> ALPHABET = ['-', '0', '9', '.', 'e', 'E', '+']
    private static final int MAXIMUM_LENGTH = 6

    private static List<String> everySpellingUpToLength(int maximumLength) {
        List<String> all = ['']
        List<String> layer = ['']
        maximumLength.times {
            layer = layer.collectMany { prefix -> ALPHABET.collect { prefix + it } }
            all.addAll(layer)
        }
        all
    }

    def "the spelling #text is valid"() {
        expect:
        JsonNumberSpelling.valid(text)

        where:
        text << ['0', '-0', '7', '-7', '10', '0.5', '1.25', '1e5', '1E5', '1e+5', '1e-5', '0e0', '-0.0e-0', '123456789',
                 '1.0E+10', '9.99e99']
    }

    def "the spelling #text is invalid"() {
        expect:
        !JsonNumberSpelling.valid(text)

        where:
        text << ['', '-', '+1', '.5', 'a', '01', '-01', '00', '1.', '1.e5', '1e', '1e+', '1e-', '1E', '1.5e', '1x', '1.5x',
                 '1e5x', '1 ', ' 1', '-a', '0x', '0.', '1..2', '1e5.5', '- 1', '1e+-5', '0.5.', '/', ':', '1/', '1:', '-/',
                 '1.5/', '1e/', '1e5:', '-:']
    }

    def "every spelling over the number alphabet up to length #MAXIMUM_LENGTH is valid exactly when RFC 8259 accepts it"() {
        given:
        def spellings = everySpellingUpToLength(MAXIMUM_LENGTH)
        def matcher = RFC_8259_NUMBER.matcher('')
        def accepted = spellings.findAll { matcher.reset(it).matches() }
        int refusedCount = spellings.size() - accepted.size()

        when:
        def acceptedByPredicate = spellings.findAll { JsonNumberSpelling.valid(it) }

        then:
        verifyAll {
            accepted.size() > 1000
            refusedCount > 1000
            acceptedByPredicate.size() == accepted.size()
            acceptedByPredicate == accepted
        }
    }

    def "digit accepts exactly the ASCII digits"() {
        expect:
        JsonNumberSpelling.digit(character as char) == expected

        where:
        character || expected
        '/'       || false
        '0'       || true
        '5'       || true
        '9'       || true
        ':'       || false
    }
}
