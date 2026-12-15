package org.libprunus.file

import java.lang.reflect.Modifier
import org.libprunus.file.fixture.FileInspectionLimitsBuilder
import org.libprunus.file.fixture.OfficeInspectionDefaults
import org.libprunus.file.fixture.RefusalLog
import spock.lang.Specification

class FileInspectionLimitsSpec extends Specification {
    private static final List<String> LIMIT_NAMES = FileInspectionLimits.Builder.declaredMethods
            .findAll { Modifier.isPublic(it.modifiers) && it.parameterCount == 1 }*.name.sort()
    private static final List<String> LIMIT_ACCESSORS = FileInspectionLimits.declaredMethods
            .findAll { !Modifier.isPrivate(it.modifiers) && !Modifier.isStatic(it.modifiers) && it.parameterCount == 0 && it.returnType.primitive }*.name.sort()
    private static final int BELOW_DEFAULT_DEPTH = FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH - 1
    private static final int ABOVE_DEFAULT_DEPTH = FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH + 1

    def "the builder setters match the limit accessors used by inspection"() {
        expect:
        verifyAll {
            !LIMIT_NAMES.isEmpty()
            LIMIT_NAMES.size() == LIMIT_ACCESSORS.size()
            LIMIT_NAMES == LIMIT_ACCESSORS
        }
    }

    def "the builder preserves each supplied limit"() {
        when:
        def limits = FileInspectionLimits.builder()
                .maximumExpandedBytes(1001L)
                .maximumMembers(12)
                .maximumDepth(13)
                .maximumOfficeXmlDepth(18)
                .jsonMaximumDepth(14)
                .jsonMaximumNumberLength(15)
                .jsonMaximumStringLength(16)
                .jsonMaximumNameLength(17)
                .build()

        then:
        verifyAll {
            limits.maximumExpandedBytes() == 1001L
            limits.maximumMembers() == 12
            limits.maximumDepth() == 13
            limits.maximumOfficeXmlDepth() == 18
            limits.jsonMaximumDepth() == 14
            limits.jsonMaximumNumberLength() == 15
            limits.jsonMaximumStringLength() == 16
            limits.jsonMaximumNameLength() == 17
        }
    }

    def "#name refuses the nonpositive value #value and logs once"() {
        given:
        def builder = new FileInspectionLimitsBuilder()
        builder."$name"(value)
        def logs = RefusalLog.capture()

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'File inspection limits must be positive'
            logs.refusals() == ["FINE File inspection refused: rule=invalid-setting stage=limit-settings setting=${name}".toString()]
            logs.omits(value.toString())
        }

        cleanup:
        logs?.close()

        where:
        [name, value] << invalidSettings()
    }

    def "limits of exactly one are accepted and carried unchanged"() {
        given:
        def builder = FileInspectionLimits.builder()
                .maximumExpandedBytes(1L)
                .maximumMembers(1)
                .maximumDepth(1)
                .maximumOfficeXmlDepth(1)
                .jsonMaximumDepth(1)
                .jsonMaximumNumberLength(1)
                .jsonMaximumStringLength(1)
                .jsonMaximumNameLength(1)

        when:
        def limits = builder.build()

        then:
        verifyAll {
            limits.maximumExpandedBytes() == 1L
            limits.maximumMembers() == 1
            limits.maximumDepth() == 1
            limits.maximumOfficeXmlDepth() == 1
            limits.jsonMaximumDepth() == 1
            limits.jsonMaximumNumberLength() == 1
            limits.jsonMaximumStringLength() == 1
            limits.jsonMaximumNameLength() == 1
        }
    }

    def "the Office XML depth is the default when unset and keeps explicit values up to the default"() {
        given:
        def builder = new FileInspectionLimitsBuilder()
        if (requested != null) builder.maximumOfficeXmlDepth(requested)

        expect:
        builder.build().maximumOfficeXmlDepth() == expected

        where:
        requested                                       || expected
        null                                            || FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH
        1                                               || 1
        BELOW_DEFAULT_DEPTH                             || BELOW_DEFAULT_DEPTH
        FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH     || FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH
    }

    def "an Office XML depth above the default is retained at #requested"() {
        given:
        def builder = new FileInspectionLimitsBuilder().maximumOfficeXmlDepth(requested)

        when:
        def limits = builder.build()

        then:
        limits.maximumOfficeXmlDepth() == requested

        where:
        requested << [ABOVE_DEFAULT_DEPTH, Integer.MAX_VALUE]
    }

    def "the Office inventory setting #name resolves configuration #configured to #expected"() {
        given:
        def builder = new FileInspectionLimitsBuilder()
        if (configured != null) builder."$name"(configured)

        when:
        def limits = builder.build()

        then:
        limits."$name"() == expected

        where:
        name                                  | configured        || expected
        'maximumOfficeRelationshipsPerSource' | null              || OfficeInspectionDefaults.RELATIONSHIPS_PER_SOURCE
        'maximumOfficeRelationshipsPerSource' | 1                 || 1
        'maximumOfficeRelationshipsPerSource' | Integer.MAX_VALUE || Integer.MAX_VALUE
        'maximumOfficeRelationshipsPerPackage'| null              || OfficeInspectionDefaults.RELATIONSHIPS_PER_PACKAGE
        'maximumOfficeRelationshipsPerPackage'| 1                 || 1
        'maximumOfficeRelationshipsPerPackage'| Integer.MAX_VALUE || Integer.MAX_VALUE
        'maximumOfficeContentTypeEntries'      | null              || OfficeInspectionDefaults.CONTENT_TYPE_ENTRIES
        'maximumOfficeContentTypeEntries'      | 1                 || 1
        'maximumOfficeContentTypeEntries'      | Integer.MAX_VALUE || Integer.MAX_VALUE
    }

    private static List<List> invalidSettings() {
        def inventorySettings = [
            'maximumOfficeRelationshipsPerSource', 'maximumOfficeRelationshipsPerPackage',
            'maximumOfficeContentTypeEntries'
        ]
        def positiveOnlySettings = LIMIT_NAMES - inventorySettings
        [positiveOnlySettings, [0, -1]].combinations() +
                [inventorySettings + 'maximumOfficeXmlDepth', [0, -97]].combinations()
    }

    def "a builder with no limit set refuses to build and logs the first invalid setting once"() {
        given:
        def logs = RefusalLog.capture()

        when:
        FileInspectionLimits.builder().build()

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'File inspection limits must be positive'
            logs.refusals() == ['FINE File inspection refused: rule=invalid-setting stage=limit-settings setting=maximumExpandedBytes']
        }

        cleanup:
        logs?.close()
    }

    def "a budget carries the maximum expanded bytes of the limits that made it and has no physical allowance yet"() {
        given:
        def limits = new FileInspectionLimitsBuilder().maximumExpandedBytes(50).build()

        when:
        def budget = limits.newBudget(limits.maximumExpandedBytes())

        then:
        verifyAll {
            budget.maximumExpandedBytes() == 50
            budget.remainingExpandedBytes() == 50
            budget.remainingPhysicalBytes() == 0
        }
    }

    def "a request byte override coexists with all four configured Office limits"() {
        given:
        def limits = new FileInspectionLimitsBuilder().maximumExpandedBytes(20L).maximumOfficeXmlDepth(3)
                .maximumOfficeRelationshipsPerSource(5).maximumOfficeRelationshipsPerPackage(7)
                .maximumOfficeContentTypeEntries(11).build()

        when:
        def budget = new FileInspectionBudget(13L, limits)

        then:
        verifyAll {
            budget.maximumExpandedBytes() == 13L
            budget.maximumOfficeXmlDepth() == 3
            budget.maximumOfficeRelationshipsPerSource() == 5
            budget.maximumOfficeRelationshipsPerPackage() == 7
            budget.maximumOfficeContentTypeEntries() == 11
        }
    }

    def "a budget carries the four JSON limits of the limits that made it"() {
        given:
        def limits = new FileInspectionLimitsBuilder()
                .jsonMaximumDepth(14)
                .jsonMaximumNumberLength(15)
                .jsonMaximumStringLength(16)
                .jsonMaximumNameLength(17)
                .build()

        when:
        def budget = limits.newBudget(limits.maximumExpandedBytes())

        then:
        verifyAll {
            budget.jsonMaximumDepth() == 14
            budget.jsonMaximumNumberLength() == 15
            budget.jsonMaximumStringLength() == 16
            budget.jsonMaximumNameLength() == 17
        }
    }

    def "a budget accepts exactly the member count and the container depth of the limits that made it"() {
        given:
        def limits = new FileInspectionLimitsBuilder().maximumMembers(12).maximumDepth(13).build()
        def budget = limits.newBudget(limits.maximumExpandedBytes())

        when:
        12.times { budget.consumeMember() }
        13.times { budget.enterContainer() }

        then:
        noExceptionThrown()
        verifyAll {
            budget.membersVisited == 12
            budget.depth == 13
        }
    }

    def "a budget refuses the member one past the member count of the limits that made it"() {
        given:
        def limits = new FileInspectionLimitsBuilder().maximumMembers(12).build()
        def budget = limits.newBudget(limits.maximumExpandedBytes())
        12.times { budget.consumeMember() }

        when:
        budget.consumeMember()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        exhausted.result() == FileInspectionResult.TOO_MANY_MEMBERS
    }

    def "a budget refuses the container one past the depth of the limits that made it"() {
        given:
        def limits = new FileInspectionLimitsBuilder().maximumDepth(13).build()
        def budget = limits.newBudget(limits.maximumExpandedBytes())
        13.times { budget.enterContainer() }

        when:
        budget.enterContainer()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        exhausted.result() == FileInspectionResult.TOO_COMPLEX
    }
}
