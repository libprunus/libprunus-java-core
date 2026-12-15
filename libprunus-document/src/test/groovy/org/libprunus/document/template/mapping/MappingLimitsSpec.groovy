package org.libprunus.document.template.mapping

import spock.lang.Specification

class MappingLimitsSpec extends Specification {
    private enum Limit {
        DEPTH('maximumDepth'), NODES('maximumNodes'), MEMBERS_AND_ITEMS('maximumMembersAndItems'),
        NAME_CHARACTERS('maximumNameCharacters'), POSITION_COMPONENTS('maximumPositionComponents'), FACTS('maximumFacts'),
        INTENTS('maximumIntents'), SINGLE_VALUE_CHARACTERS('maximumSingleValueCharacters'), TOTAL_CHARACTERS('maximumTotalCharacters')

        final String propertyName

        Limit(String propertyName) { this.propertyName = propertyName }
    }

    def 'zero is a valid #limit limit and preserves the other defaults'() {
        given:
        def builder = MappingLimits.builder()
        def name = limit.propertyName

        when:
        def configured = builder."$name"(0).build()

        then:
        verifyAll {
            configured."$name" == 0
            (Limit.values().toList() - limit).every { configured."${it.propertyName}" == MappingLimits.DEFAULT."${it.propertyName}" }
        }

        where:
        limit << Limit.values()
    }

    def 'a negative #limit leaves the last accepted limit in place'() {
        given:
        def name = limit.propertyName
        def builder = MappingLimits.builder()."$name"(1)

        when:
        builder."$name"(-1)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Limit must be nonnegative'
            builder.build()."$name" == 1
        }

        where:
        limit << Limit.values()
    }
}
