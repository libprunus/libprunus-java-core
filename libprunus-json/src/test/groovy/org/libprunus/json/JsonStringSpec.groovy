package org.libprunus.json

import spock.lang.Specification

class JsonStringSpec extends Specification {

    def "a string constructed from #scenario preserves the exact UTF-16 code units"() {
        given:
        String source = input

        when:
        def value = new JsonString(source).value()

        then:
        source.equals(value)

        where:
        scenario                                      | input
        'empty text'                                  | ''
        'accented and supplementary text'             | 'é中😀'
        'text containing whitespace and escape marks' | '  first\nsecond\t"\\  '
    }

    def "constructing a string from Java null throws without returning a string"() {
        given:
        String source = null

        when:
        new JsonString(source)

        then:
        thrown(NullPointerException)
    }

    def "string equality for #scenario uses exact code units and equal strings share a hash"() {
        given:
        def first = new JsonString(firstText)
        def second = new JsonString(new String(secondText.toCharArray()))

        when:
        def forward = first.equals(second)
        def backward = second.equals(first)
        def firstHash = first.hashCode()
        def secondHash = second.hashCode()

        then:
        verifyAll {
            forward == expectedEqual
            backward == expectedEqual
            !expectedEqual || firstHash == secondHash
        }

        where:
        scenario                                       | firstText | secondText || expectedEqual
        'identical supplementary text'                 | 'é😀' | 'é😀' || true
        'precomposed é / e followed by combining acute' | 'é' | 'é' || false
    }
}
