package org.libprunus.core.text

import spock.lang.Specification

class Utf16Spec extends Specification {
    private static final String HIGH_SURROGATE = String.valueOf((char) 0xD800)
    private static final String LOW_SURROGATE = String.valueOf((char) 0xDC00)
    private static final String SUPPLEMENTARY_CHARACTER = '😀'

    def "isScalar classifies code point #codePoint as #expected"() {
        when:
        boolean scalar = Utf16.isScalar(codePoint)

        then:
        scalar == expected

        where:
        codePoint || expected
        -1        || false
        0x0000    || true
        0xD7FF    || true
        0xD800    || false
        0xDBFF    || false
        0xDC00    || false
        0xDFFF    || false
        0xE000    || true
        0xFFFF    || true
        0x10000   || true
        0x10FFFF  || true
        0x110000  || false
    }

    def "isWellFormed classifies #shape as #expected"() {
        given:
        char[] characters = input.toCharArray()

        when:
        boolean wellFormed = Utf16.isWellFormed(characters)

        then:
        wellFormed == expected

        where:
        shape                                  | input                                            || expected
        'empty text'                           | ''                                               || true
        'plain ASCII'                          | 'abc'                                            || true
        'a valid pair'                         | 'a' + SUPPLEMENTARY_CHARACTER + 'b'              || true
        'two valid pairs'                      | SUPPLEMENTARY_CHARACTER * 2                      || true
        'a lone high surrogate'                | 'ab' + HIGH_SURROGATE + 'cd'                      || false
        'a lone low surrogate'                 | 'ab' + LOW_SURROGATE + 'cd'                       || false
        'a trailing high surrogate'            | 'ab' + HIGH_SURROGATE                             || false
        'a leading low surrogate'              | LOW_SURROGATE + 'ab'                              || false
        'a reversed pair'                      | LOW_SURROGATE + HIGH_SURROGATE                    || false
        'a high surrogate before a valid pair' | HIGH_SURROGATE + SUPPLEMENTARY_CHARACTER         || false
        'a valid pair before a low surrogate'  | SUPPLEMENTARY_CHARACTER + LOW_SURROGATE          || false
    }
}
