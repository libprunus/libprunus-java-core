package org.libprunus.ai.routing

import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class SlotCandidateSpec extends Specification {
    private static final InstanceId INSTANCE = new InstanceId('kite-instance')
    private static final PhysicalSlot PHYSICAL = new PhysicalSlot(new BackendId('kite-backend'), 1)
    private static final SlotGeneration GENERATION = new SlotGeneration(1L)

    def "a complete slot candidate is accepted without a refusal"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new SlotCandidate(INSTANCE, PHYSICAL, GENERATION)

        then:
        noExceptionThrown()
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "a missing #missing refuses a slot candidate"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new SlotCandidate(instance, physical, generation)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Slot candidate fields are required'
            log.assertRefusal(RefusalRule.REQUIRED.label(), 'slot candidate fields')
        }

        cleanup:
        log?.close()

        where:
        missing          | instance | physical | generation
        'instance'       | null     | PHYSICAL | GENERATION
        'physical slot'  | INSTANCE | null     | GENERATION
        'generation'     | INSTANCE | PHYSICAL | null
    }
}
