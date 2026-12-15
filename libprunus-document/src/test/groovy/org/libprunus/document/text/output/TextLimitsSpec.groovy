package org.libprunus.document.text.output

import spock.lang.Specification

class TextLimitsSpec extends Specification {
    private static final int SAMPLE_LIMIT = 1500
    private static final String MESSAGE = 'Text limits must be positive'

    def "builder accepts a positive limit and reads it back"() {
        when:
        def limits = TextLimits.builder().maximumOutputBytes(value).build()

        then:
        limits.maximumOutputBytes() == value

        where:
        value << [1, SAMPLE_LIMIT, Integer.MAX_VALUE]
    }

    def "a zero or negative limit is refused"() {
        when:
        TextLimits.builder().maximumOutputBytes(value).build()

        then:
        IllegalArgumentException refusal = thrown()
        refusal.message == MESSAGE

        where:
        value << [0, -1, Integer.MIN_VALUE]
    }

    def "a builder defaults to the document output byte budget"() {
        expect:
        TextLimits.builder().build().maximumOutputBytes() == 4 * 1024 * 1024
    }
}
