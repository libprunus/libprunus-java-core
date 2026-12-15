package org.libprunus.document.word.inspection

import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.packagefile.WordSpool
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
            WordSpool.inspectionLimits(limits).maximumExpandedBytes() == 9000L
            WordSpool.inspectionLimits(limits).maximumMembers() == 12
            WordSpool.inspectionLimits(limits).maximumDepth() == 1
            WordSpool.inspectionLimits(limits).jsonMaximumDepth() == 1
            WordSpool.inspectionLimits(limits).jsonMaximumNumberLength() == 1
            WordSpool.inspectionLimits(limits).jsonMaximumStringLength() == 1
            WordSpool.inspectionLimits(limits).jsonMaximumNameLength() == 1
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
