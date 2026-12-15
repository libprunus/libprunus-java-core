package org.libprunus.json

import spock.lang.Specification

class CanonicalNumberAlgorithmSpec extends Specification {

    static final int LONG_LITERAL_ZEROS = 400

    def "render gives the RFC 8785 serialization of #literal"() {
        expect:
        CanonicalNumber.render(literal) == expected

        where:
        literal                                    || expected
        '0'                                        || '0'
        '-0'                                       || '0'
        '-0.0'                                     || '0'
        '0e5'                                      || '0'
        '1.0'                                      || '1'
        '1e0'                                      || '1'
        '1E30'                                     || '1e+30'
        '-1.5'                                     || '-1.5'
        '4.50'                                     || '4.5'
        '2e-3'                                     || '0.002'
        '100E-2'                                   || '1'
        '1E+2'                                     || '100'
        '0.000000000000000000000000001'            || '1e-27'
        '5e-324'                                   || '5e-324'
        '4.9406564584124654e-324'                  || '5e-324'
        '-5e-324'                                  || '-5e-324'
        '1.7976931348623157e308'                   || '1.7976931348623157e+308'
        '1.7976931348623158e308'                   || '1.7976931348623157e+308'
        '-1.7976931348623157e308'                  || '-1.7976931348623157e+308'
        '9007199254740992'                         || '9007199254740992'
        '-9007199254740992'                        || '-9007199254740992'
        '295147905179352825856'                    || '295147905179352830000'
        '9.999999999999997e22'                     || '9.999999999999997e+22'
        '1e23'                                     || '1e+23'
        '1.0000000000000001e23'                    || '1.0000000000000001e+23'
        '999999999999999700000'                    || '999999999999999700000'
        '999999999999999900000'                    || '999999999999999900000'
        '1e21'                                     || '1e+21'
        '999999999999999999999'                    || '1e+21'
        '1.5e21'                                   || '1.5e+21'
        '1e20'                                     || '100000000000000000000'
        '12345678901234567890'                     || '12345678901234567000'
        '123e20'                                   || '1.23e+22'
        '9.999999999999997e-7'                     || '9.999999999999997e-7'
        '1e-6'                                     || '0.000001'
        '0.000001'                                 || '0.000001'
        '1.5e-6'                                   || '0.0000015'
        '1e-7'                                     || '1e-7'
        '0.0000001'                                || '1e-7'
        '1.5e-7'                                   || '1.5e-7'
        '333333333.33333329'                       || '333333333.3333333'
        '333333333.3333332'                        || '333333333.3333332'
        '333333333.33333325'                       || '333333333.33333325'
        '-0.0000033333333333333333'                || '-0.0000033333333333333333'
        '1424953923781206.25'                      || '1424953923781206.2'
        '123456789e-9'                             || '0.123456789'
        '0.30000000000000004'                      || '0.30000000000000004'
        '123456789012345678901234567890'           || '1.2345678901234568e+29'
        '0.1000000000000000055511151231257827'     || '0.1'
    }

    def "the exact decimal of the binary64 with bits #bits is serialized as the RFC 8785 Appendix B sample #expected"() {
        given:
        def exactLiteral = new BigDecimal(Double.longBitsToDouble(Long.parseUnsignedLong(bits, 16))).toString()

        expect:
        CanonicalNumber.render(exactLiteral) == expected

        where:
        bits               || expected
        '0000000000000000' || '0'
        '8000000000000000' || '0'
        '0000000000000001' || '5e-324'
        '8000000000000001' || '-5e-324'
        '7fefffffffffffff' || '1.7976931348623157e+308'
        'ffefffffffffffff' || '-1.7976931348623157e+308'
        '4340000000000000' || '9007199254740992'
        'c340000000000000' || '-9007199254740992'
        '4430000000000000' || '295147905179352830000'
        '44b52d02c7e14af5' || '9.999999999999997e+22'
        '44b52d02c7e14af6' || '1e+23'
        '44b52d02c7e14af7' || '1.0000000000000001e+23'
        '444b1ae4d6e2ef4e' || '999999999999999700000'
        '444b1ae4d6e2ef4f' || '999999999999999900000'
        '444b1ae4d6e2ef50' || '1e+21'
        '3eb0c6f7a0b5ed8c' || '9.999999999999997e-7'
        '3eb0c6f7a0b5ed8d' || '0.000001'
        '41b3de4355555553' || '333333333.3333332'
        '41b3de4355555554' || '333333333.33333325'
        '41b3de4355555555' || '333333333.3333333'
        '41b3de4355555556' || '333333333.3333334'
        '41b3de4355555557' || '333333333.33333343'
        'becbf647612f3696' || '-0.0000033333333333333333'
        '43143ff3c1cb0959' || '1424953923781206.2'
    }

    def "the smallest positive binary64 is written as one digit whichever of its spellings the literal uses"() {
        expect:
        CanonicalNumber.render(literal) == '5e-324'

        where:
        literal << ['4.9E-324', '5e-324', '4.9406564584124654e-324']
    }

    def "a literal exactly halfway between two binary64 values rounds to the even one and a hair above rounds up"() {
        expect:
        CanonicalNumber.render(literal) == expected

        where:
        literal                                          || expected
        '9007199254740993'                               || '9007199254740992'
        '9007199254740993.0000000000000000000000001'     || '9007199254740994'
        '9007199254740995'                               || '9007199254740996'
    }

    def "a literal with hundreds of digits keeps its value through the exponent for #scenario"() {
        expect:
        CanonicalNumber.render(literal) == expected

        where:
        scenario              | literal                                           || expected
        'long integer part'   | '1' + '0' * LONG_LITERAL_ZEROS + 'e-400'          || '1'
        'long fraction zeros' | '0.' + '0' * LONG_LITERAL_ZEROS + '1e400'         || '0.1'
        'underflow'           | '0.' + '0' * LONG_LITERAL_ZEROS + '1e-9999999999' || '0'
        'long integer tail'   | '1' + '0' * LONG_LITERAL_ZEROS + '.5e-400'        || '1'
    }

    def "a magnitude that rounds to zero is written as zero for either sign"() {
        expect:
        CanonicalNumber.render(literal) == '0'

        where:
        literal << ['1e-9999999999', '-1e-9999999999', '2.4703282292062327e-324', '-2.4703282292062327e-324', '1e-400']
    }

    def "a magnitude just above half the smallest subnormal rounds up to it"() {
        expect:
        CanonicalNumber.render('2.4703282292062328e-324') == '5e-324'
    }

    def "a literal of kind #scenario that rounds to infinity has no binary64 serialization"() {
        expect:
        CanonicalNumber.render(literal) == null

        where:
        scenario              | literal
        'small overflow'      | '1e400'
        'negative overflow'   | '-1e400'
        'above max'           | '1.8e308'
        'above midpoint'      | '1.7976931348623159e308'
        'huge exponent'       | '1e9999999999'
        'negative huge'       | '-1e9999999999'
        'many digits'         | '1' + '0' * LONG_LITERAL_ZEROS
    }
}
