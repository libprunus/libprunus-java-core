package org.libprunus.json

import spock.lang.Specification

class JsonNumberSpec extends Specification {

    def "constructing a number from the valid literal #input preserves the exact spelling"() {
        given:
        String literal = input

        when:
        def storedLiteral = new JsonNumber(literal).literal()

        then:
        literal.equals(storedLiteral)

        where:
        input << ['0', '-0', '1.0', '1e0', '1e9999999999', '1E+2', '-1.5e-3', '123', '0.5', '-0.0', '0e0', '0E+1']
    }

    def "constructing a number from #scenario throws the expected exception without returning a number"() {

        when:
        new JsonNumber(literal)

        then:
        thrown(expectedException)

        where:
        scenario                    | literal    || expectedException
        'a leading zero'            | '01'       || IllegalArgumentException
        'empty text'                | ''         || IllegalArgumentException
        'an isolated minus sign'    | '-'        || IllegalArgumentException
        'a leading plus sign'      | '+1'       || IllegalArgumentException
        'a missing fraction digit' | '1.'       || IllegalArgumentException
        'a missing integer digit'  | '.5'       || IllegalArgumentException
        'a missing exponent digit' | '1e'       || IllegalArgumentException
        'an exponent sign alone'   | '1e+'      || IllegalArgumentException
        'hexadecimal notation'     | '0x1'      || IllegalArgumentException
        'leading whitespace'       | ' 1'       || IllegalArgumentException
        'trailing whitespace'      | '1 '       || IllegalArgumentException
        'NaN'                      | 'NaN'      || IllegalArgumentException
        'Infinity'                 | 'Infinity' || IllegalArgumentException
        'Java null'                | null       || NullPointerException
    }

    def "rejecting a literal reports its length and never echoes the literal"() {
        given:
        String literal = '12abc34'

        when:
        new JsonNumber(literal)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message.contains(String.valueOf(literal.length()))
            !failure.message.contains(literal)
        }
    }

    def "number equality uses the original literal and equal numbers share a hash"() {
        given:
        def first = new JsonNumber(firstLiteral)
        def second = new JsonNumber(new String(secondLiteral.toCharArray()))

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
        firstLiteral | secondLiteral || expectedEqual
        '1.0'        | '1.0'         || true
        '1.0'        | '1e0'         || false
        '0'          | '-0'          || false
    }
}
