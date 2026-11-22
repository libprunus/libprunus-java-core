package org.libprunus.file

import java.lang.reflect.Modifier
import org.libprunus.file.fixture.FileInspectionLimitsBuilder
import spock.lang.Specification

class FileInspectionLimitsSpec extends Specification {
    private static final List<String> LIMIT_NAMES = FileInspectionLimits.Builder.declaredMethods
            .findAll { Modifier.isPublic(it.modifiers) && it.parameterCount == 1 }*.name.sort()
    private static final List<String> LIMIT_ACCESSORS = FileInspectionLimits.declaredMethods
            .findAll { Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) && it.parameterCount == 0 && it.returnType.primitive }*.name.sort()

    def "the builder setters the matrix derives are exactly the limits the limits expose"() {
        expect:
        verifyAll {
            !LIMIT_NAMES.isEmpty()
            LIMIT_NAMES.size() == LIMIT_ACCESSORS.size()
            LIMIT_NAMES == LIMIT_ACCESSORS
        }
    }

    def "a builder carries each of the seven named limits into the limits it builds"() {
        when:
        def limits = FileInspectionLimits.builder()
                .maximumExpandedBytes(1001L)
                .maximumMembers(12)
                .maximumDepth(13)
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
            limits.jsonMaximumDepth() == 14
            limits.jsonMaximumNumberLength() == 15
            limits.jsonMaximumStringLength() == 16
            limits.jsonMaximumNameLength() == 17
        }
    }

    def "any single limit that is not positive refuses the limits while the other six are valid"() {
        given:
        def builder = new FileInspectionLimitsBuilder()
        builder."$name"(value)

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'File inspection limits must be positive'

        where:
        [name, value] << [LIMIT_NAMES, [0, -1]].combinations()
    }

    def "limits of exactly one are accepted and carried unchanged"() {
        given:
        def builder = FileInspectionLimits.builder()
                .maximumExpandedBytes(1L)
                .maximumMembers(1)
                .maximumDepth(1)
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
            limits.jsonMaximumDepth() == 1
            limits.jsonMaximumNumberLength() == 1
            limits.jsonMaximumStringLength() == 1
            limits.jsonMaximumNameLength() == 1
        }
    }

    def "a builder with no limit set refuses to build"() {
        when:
        FileInspectionLimits.builder().build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'File inspection limits must be positive'
    }

    def "a budget carries the maximum expanded bytes of the limits that made it and has no physical allowance yet"() {
        given:
        def limits = new FileInspectionLimitsBuilder().maximumExpandedBytes(50).build()

        when:
        def budget = limits.newBudget()

        then:
        verifyAll {
            budget.maximumExpandedBytes() == 50
            budget.remainingExpandedBytes() == 50
            budget.remainingPhysicalBytes() == 0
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
        def budget = limits.newBudget()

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
        def budget = limits.newBudget()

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
        def budget = limits.newBudget()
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
        def budget = limits.newBudget()
        13.times { budget.enterContainer() }

        when:
        budget.enterContainer()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        exhausted.result() == FileInspectionResult.TOO_COMPLEX
    }
}
