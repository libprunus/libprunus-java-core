package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withInstructionVersionLength

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class InstructionVersionSpec extends Specification {
    private static final int MAXIMUM_UTF16_UNITS = 1_024

    def "retains a qualified version at the UTF-16 limit without normalization"() {
        given:
        def bounds = withInstructionVersionLength(cap)
        def text = 'é' + 'a'.repeat(cap - 3) + '🪁'

        when:
        def version = construction.invoke({ new InstructionVersion(text) }, { new InstructionVersion(text, bounds) })

        then:
        verifyAll {
            version.text() == text
            version.text().length() == cap
            version.text() != text.toUpperCase(Locale.ROOT)
        }

        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_UTF16_UNITS], [ConstructionEntryPoint.CONFIGURED, 8], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "rejects the first UTF-16 unit over the selected version limit"() {
        given:
        def bounds = withInstructionVersionLength(cap)
        def text = 'a'.repeat(cap - 1) + '🪁'
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        construction.invoke({ new InstructionVersion(text) }, { new InstructionVersion(text, bounds) })

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Instruction version length is out of range'
        log.assertRefusal(RefusalRule.UTF16_LENGTH_LIMIT.label(), 'instruction version')

        cleanup:
        log?.close()

        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_UTF16_UNITS], [ConstructionEntryPoint.CONFIGURED, 8], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "rejects an empty instruction version with the version range diagnostic"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new InstructionVersion('')

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Instruction version length is out of range'
        log.assertRefusal(RefusalRule.RANGE.label(), 'instruction version')

        cleanup:
        log?.close()
    }
}
