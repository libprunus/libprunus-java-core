package org.libprunus.ai.construction.decimal

import spock.lang.Specification

class DecimalValueSpec extends Specification {

    def "canonicalizing a decimal preserves its value and strips all representable trailing zeros"() {
        given:
        def input = new BigDecimal(new BigInteger(coefficient), scale)

        when:
        def canonical = DecimalValue.canonical(input)

        then:
        verifyAll {
            canonical.unscaledValue() == new BigInteger(expectedCoefficient)
            canonical.scale() == expectedScale
            canonical.compareTo(input) == 0
        }

        where:
        coefficient | scale                 || expectedCoefficient | expectedScale
        '10500'     | 4                     || '105'               | 2
        '0'         | 4                     || '0'                 | 0
        '50'        | -3                    || '5'                 | -4
        '51'        | Integer.MIN_VALUE     || '51'                | Integer.MIN_VALUE
        '500'       | Integer.MIN_VALUE + 1 || '50'                | Integer.MIN_VALUE
        '5010'      | Integer.MIN_VALUE + 1 || '501'               | Integer.MIN_VALUE
        '0'         | Integer.MIN_VALUE     || '0'                 | 0
    }
}
