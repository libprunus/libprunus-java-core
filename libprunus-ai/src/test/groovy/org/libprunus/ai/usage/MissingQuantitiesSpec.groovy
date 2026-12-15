package org.libprunus.ai.usage

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder

import spock.lang.Specification

class MissingQuantitiesSpec extends Specification {

    def "keeps unreported and inapplicable counts separate and exact"() {
        given:
        def builder = MissingQuantities.builder().unreported(9_223_372_036_854_775_808G).notApplicable(5G)

        when:
        def missing = builder.build()

        then:
        missing.unreported() == 9_223_372_036_854_775_808G
        missing.notApplicable() == 5G
    }

    def "compares both missing counts independently (#other)"() {
        given:
        def missing = MissingQuantities.builder().unreported(2G).notApplicable(3G).build()

        when:
        def matches = missing.equals(other)

        then:
        matches == equal

        where:
        other                                                          || equal
        MissingQuantities.builder().unreported(2G).notApplicable(3G).build() || true
        MissingQuantities.builder().unreported(1G).notApplicable(3G).build() || false
        MissingQuantities.builder().unreported(2G).notApplicable(1G).build() || false
        5G                                                             || false
    }

    def "refuses negative coverage for either missing quantity state (#missingKind)"() {
        given:
        def builder = MissingQuantities.builder()

        when:
        builder.unreported(unreported).notApplicable(notApplicable).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        missingKind     | unreported | notApplicable || message
        'unreported'    | -1G        | 0G || 'Unreported coverage must be nonnegative'
        'not applicable'| 0G         | -1G || 'Not applicable coverage must be nonnegative'
    }

    def "building missing quantities retains each count"() {
        given:
        def builder = MissingQuantities.builder().unreported(2G).notApplicable(3G)

        when:
        def original = builder.build()

        then:
        verifyAll {
            original.unreported() == 2G
            original.notApplicable() == 3G
        }
    }

    def "refuses to publish missing counts twice from one builder"() {
        given:
        def builder = spentBuilder(MissingQuantities.builder().unreported(2G).notApplicable(3G))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }
}
