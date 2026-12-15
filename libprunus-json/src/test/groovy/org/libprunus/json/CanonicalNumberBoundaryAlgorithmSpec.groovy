package org.libprunus.json

import spock.lang.Specification

class CanonicalNumberBoundaryAlgorithmSpec extends Specification {

    private static final int ROUNDING_PREFIX_DIGITS = 800
    private static final String HALFWAY_BELOW = '9007199254740993.'

    def "an all digit literal of up to fifteen digits is returned as written, and only a lone negative zero changes"() {
        expect:
        CanonicalNumber.render(literal) == expected

        where:
        literal              || expected
        '-0'                 || '0'
        '-5'                 || '-5'
        '-10'                || '-10'
        '10'                 || '10'
        '7'                  || '7'
        '123456789012345'    || '123456789012345'
        '-123456789012345'   || '-123456789012345'
    }

    def "an all digit literal of sixteen digits goes through binary64 and keeps an exactly representable value"() {
        expect:
        CanonicalNumber.render(literal) == expected

        where:
        literal               || expected
        '1234567890123456'    || '1234567890123456'
        '-1234567890123456'   || '-1234567890123456'
        '12345678901234567'   || '12345678901234568'
    }

    def "a value below half the smallest subnormal rounds to zero and the first value above it does not"() {
        expect:
        CanonicalNumber.render(literal) == expected

        where:
        literal    || expected
        '1e-324'   || '0'
        '2e-324'   || '0'
        '3e-324'   || '5e-324'
        '9e-325'   || '0'
        '1e-325'   || '0'
    }

    def "the largest decimal exponent that stays finite is serialized and the next one has no serialization"() {
        expect:
        CanonicalNumber.render(literal) == expected

        where:
        literal   || expected
        '1e308'   || '1e+308'
        '1e309'   || null
    }

    def "digits beyond the rounding prefix decide a halfway value only when one of them is not zero"() {
        expect:
        CanonicalNumber.render(literal) == expected

        where:
        literal                                                               || expected
        HALFWAY_BELOW + '0' * ROUNDING_PREFIX_DIGITS + '1'                     || '9007199254740994'
        HALFWAY_BELOW + '0' * (ROUNDING_PREFIX_DIGITS - 17) + '1'              || '9007199254740994'
        HALFWAY_BELOW + '0' * (ROUNDING_PREFIX_DIGITS + 100)                   || '9007199254740992'
        HALFWAY_BELOW + '0' * ROUNDING_PREFIX_DIGITS + '1' + '0' * 50          || '9007199254740994'
        HALFWAY_BELOW + '0' * ROUNDING_PREFIX_DIGITS + '0' * 50 + '1'          || '9007199254740994'
        '-' + HALFWAY_BELOW + '0' * ROUNDING_PREFIX_DIGITS + '1'               || '-9007199254740994'
    }

    def "a value whose binary64 neighbours are unevenly spaced uses the farther rounding to round trip"() {
        expect:
        CanonicalNumber.render(literal) == literal

        where:
        literal << ['7.120236347223045e-307', '7.291122019556398e-304', '8.209073602596753e-289', '5.858190679279809e-244']
    }
}
