package org.libprunus.document.rendering

import org.libprunus.json.JsonNumber
import spock.lang.Specification

class ScalarTextSpec extends Specification {

    def "normalizes each CRLF CR or LF line break to exactly one LF"() {
        when:
        def actual = ScalarText.normalizeLines(text)

        then:
        actual == expected

        where:
        text                  || expected
        ''                    || ''
        'ready'               || 'ready'
        'a\r\nb'              || 'a\nb'
        'a\rb'                || 'a\nb'
        'a\nb'                || 'a\nb'
        'a\r\nb\rc\nd'        || 'a\nb\nc\nd'
        'a\r\n\r\nb'          || 'a\n\nb'
        'a\r\rb'              || 'a\n\nb'
        'a\n\nb'              || 'a\n\nb'
        'a\n\rb'              || 'a\n\nb'
        'a\r\n\nb'            || 'a\n\nb'
        'a\r\n'               || 'a\n'
        '\r\n'                || '\n'
        '\r'                  || '\n'
        '  a \r\n b  '        || '  a \n b  '
    }

    def "leaves non-ASCII text and other Unicode separators untouched while normalizing breaks"() {
        when:
        def actual = ScalarText.normalizeLines(raw)

        then:
        actual == normalized

        where:
        scenario                 | raw                                | normalized
        'CJK around a break'     | '甲\r\n乙'                 | '甲\n乙'
        'line separator kept'    | 'a\u2028b'                        | 'a\u2028b'
        'paragraph separator'    | 'a\u2029b\rc'                    | 'a\u2029b\nc'
    }

    def "preserves the original number lexeme when numerically equal inputs have different spellings"() {
        when:
        def actual = ScalarText.number(new JsonNumber(lexical))

        then:
        actual == lexical

        where:
        lexical << ['1000', '1e3', '1000.0', '1E+3', '-0', '0.10', '-12.50e-2']
    }

    def "keeps numerically equal spellings distinct from one another"() {
        given:
        def spellings = ['1000', '1e3', '1000.0']

        when:
        def texts = spellings.collect { ScalarText.number(new JsonNumber(it)) }

        then:
        verifyAll {
            texts.size() == spellings.size()
            texts.toSet().size() == spellings.size()
            texts == spellings
        }
    }

    def "spells each boolean as its exact lowercase literal"() {
        when:
        def actual = ScalarText.bool(value)

        then:
        actual == expected

        where:
        value || expected
        true  || 'true'
        false || 'false'
    }
}
