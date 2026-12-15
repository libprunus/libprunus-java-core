package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservation
import static org.libprunus.ai.routing.fixture.RoutingTestData.registeredSlots
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyFor

import java.util.concurrent.Callable
import org.libprunus.ai.admission.fixture.AdmissionRace
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class LocalSlotAuthorityConcurrencyIntegrationSpec extends Specification {

    def "concurrent holds through registered aliases of one physical key yield one holder and one busy result"() {
        given:
        def first = slotCandidate()
        def physical = first.physical()
        def alternate = slotCandidate([physical: physical, instance: new InstanceId('reed-boat-instance')])
        def registration = registeredSlots([first, alternate])
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def requests = [first, alternate].collect { candidate ->
            slotReservation([slot: candidate, topology: topologyFor(registration, [candidate])])
        }
        def log = RefusalLogCapture.includingCaseWorkers(RuleRefusal)
        def holds = requests.collect { request -> { authority.hold(request) } as Callable<SlotHolding> }

        when:
        def results = AdmissionRace.run(holds)
        def granted = results.findAll { result -> result instanceof SlotHolding.Held }
        def busy = results.count { result -> result instanceof SlotHolding.Busy }
        def persisted = authority.held(physical)

        then:
        verifyAll {
            granted.size() == 1
            busy == 1
            log.assertRefusal(RefusalRule.OCCUPANCY.label(), 'slot hold')
            granted.every { result -> result.reservation().request() == requests[results.indexOf(result)] }
            persisted == new SlotReading.Held(granted.first().reservation())
        }

        cleanup:
        log?.close()
    }

    def "concurrent equal requests both return the one reservation persisted for the physical key"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def registration = registeredSlots([candidate])
        def topology = topologyFor(registration, [candidate])
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def firstRequest = slotReservation(topology: topology)
        def secondRequest = slotReservation(topology: topology)
        def holds = [firstRequest, secondRequest].collect { request ->
            { authority.hold(request) } as Callable<SlotHolding>
        }

        when:
        def results = AdmissionRace.run(holds)
        def persisted = authority.held(physical)

        then:
        verifyAll {
            results[0] instanceof SlotHolding.Held
            results[1] == results[0]
            results[0].reservation().request() == firstRequest
            persisted == new SlotReading.Held(results[0].reservation())
        }
    }
}
