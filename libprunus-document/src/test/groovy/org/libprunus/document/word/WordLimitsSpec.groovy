package org.libprunus.document.word

import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class WordLimitsSpec extends Specification {

    def 'builder exposes every configured value and maps the file inspection limits with the JSON limits set to one'() {
        when:
        WordLimits limits = WordLimits.builder()
                .maximumTemplateBytes(1500L)
                .maximumExpandedBytes(9000L)
                .maximumPackageEntries(12)
                .maximumNesting(5)
                .maximumItems(40)
                .maximumValueCharacters(250)
                .build()

        then:
        verifyAll {
            limits.maximumTemplateBytes() == 1500L
            limits.maximumNesting() == 5
            limits.maximumItems() == 40
            limits.maximumValueCharacters() == 250
            limits.inspectionLimits().maximumExpandedBytes() == 9000L
            limits.inspectionLimits().maximumMembers() == 12
            limits.inspectionLimits().maximumDepth() == 1
            limits.inspectionLimits().jsonMaximumDepth() == 1
            limits.inspectionLimits().jsonMaximumNumberLength() == 1
            limits.inspectionLimits().jsonMaximumStringLength() == 1
            limits.inspectionLimits().jsonMaximumNameLength() == 1
        }
    }

    def 'the smallest positive value of every limit is accepted'() {
        when:
        WordLimitsBuilder.limits([(name): 1])

        then:
        notThrown(IllegalArgumentException)

        where:
        name << [
            'maximumTemplateBytes',
            'maximumExpandedBytes',
            'maximumPackageEntries',
            'maximumNesting',
            'maximumItems',
            'maximumValueCharacters'
        ]
    }

    def 'a zero or negative value of any limit is refused'() {
        when:
        WordLimitsBuilder.limits([(name): value])

        then:
        thrown(IllegalArgumentException)

        where:
        [name, value] << [
            [
                'maximumTemplateBytes',
                'maximumExpandedBytes',
                'maximumPackageEntries',
                'maximumNesting',
                'maximumItems',
                'maximumValueCharacters'
            ],
            [0, -1]
        ].combinations()
    }

    def 'a builder that sets no limit is refused'() {
        when:
        WordLimits.builder().build()

        then:
        thrown(IllegalArgumentException)
    }
}
