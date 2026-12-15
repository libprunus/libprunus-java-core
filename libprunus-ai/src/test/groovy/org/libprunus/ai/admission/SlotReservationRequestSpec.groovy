package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.ORIGINAL_WINDOW_END
import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservationBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.routing.fixture.RoutingTestData.HARD_TASK_BOUND
import static org.libprunus.ai.routing.fixture.RoutingTestData.exclusiveLimit
import static org.libprunus.ai.routing.fixture.RoutingTestData.registeredSlots
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistration
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyBuilder
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyFor

import java.time.Instant
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.ai.routing.SlotMode
import spock.lang.Specification

class SlotReservationRequestSpec extends Specification {

    def "the request retains its original exchange and derives the selected physical bound from its topology"() {
        given:
        def selected = slotCandidate()
        def target = destination()
        def exchange = new ExchangeId('reed-boat-exchange')
        def topology = topologyFor(registeredSlots([selected]), [selected])
        def builder = slotReservationBuilder([slot: selected, destination: target, exchange: exchange, topology: topology])

        when:
        def request = builder.build()

        then:
        verifyAll {
            request.slot() == selected
            request.destination() == target
            request.exchange() == exchange
            request.windowEnd() == ORIGINAL_WINDOW_END
            request.hardTaskBound() == HARD_TASK_BOUND
        }
    }

    def "a request recognizes its original registration and refuses a separately issued registration with identical facts"() {
        given:
        def candidate = slotCandidate()
        def original = registeredSlots([candidate])
        def separatelyIssued = registeredSlots([candidate])
        def request = slotReservation(topology: topologyFor(original, [candidate]))

        when:
        def acceptsOriginal = request.registeredWith(original)
        def acceptsSeparate = request.registeredWith(separatelyIssued)

        then:
        verifyAll {
            acceptsOriginal
            !acceptsSeparate
        }
    }

    def "equal requests hash equally and a changed #field makes a request unequal"() {
        given:
        def candidate = slotCandidate()
        def topology = topologyFor(registeredSlots([candidate]), [candidate])
        def fields = [topology: topology]
        def first = slotReservation(fields)
        def equivalent = slotReservation(fields)
        def changed = slotReservation(fields + overrides)

        when:
        def equal = first.equals(equivalent)
        def equalAfterChange = first.equals(changed)
        def firstHash = first.hashCode()
        def equivalentHash = equivalent.hashCode()

        then:
        verifyAll {
            equal
            !equalAfterChange
            firstHash == equivalentHash
        }

        where:
        field           | overrides
        'slot'          | alternateSlotFields()
        'destination'   | [destination: destination(receiver: new ReceiverId('reed-boat-receiver'))]
        'exchange'      | [exchange: new ExchangeId('reed-boat-exchange')]
        'window end'    | [windowEnd: ORIGINAL_WINDOW_END.plusNanos(1)]
        'derived bound' | changedBoundFields()
    }

    def "build requires #missing"() {
        given:
        def builder = slotReservationBuilder([:], [missing] as Set)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        missing || message
        'slot' || 'Slot is required'
        'destination' || 'Destination is required'
        'exchange' || 'Exchange is required'
        'windowEnd' || 'Window end is required'
        'topology' || 'Slot topology is required'
    }

    def "build refuses #invalid"() {
        given:

        when:
        slotReservationBuilder(overrides).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        invalid                         | overrides || message
        'the first nanosecond beyond the recovery range' | [windowEnd: Instant.MAX.minus(HARD_TASK_BOUND).plusNanos(1)] || 'Slot recovery bounds exceed the supported range'
        'an overflowing recovery sum'   | [windowEnd: Instant.MAX] || 'Slot recovery bounds exceed the supported range'
        'affinity topology'             | [topology: topologyBuilder(mode: SlotMode.AFFINITY).build()] || 'Slot must belong to the exclusive topology'
        'a slot excluded from selection' | [slot: slotCandidate(instance: new InstanceId('reed-boat-instance')),
                                            topology: topologyBuilder().build()] || 'Slot must belong to the exclusive topology'
    }

    def "accepts a window whose registered hard-task bound ends at Instant.MAX"() {
        given:
        def windowEnd = Instant.MAX.minus(HARD_TASK_BOUND)
        def builder = slotReservationBuilder(windowEnd: windowEnd)

        when:
        def request = builder.build()

        then:
        request.windowEnd() == windowEnd
        request.hardTaskBound() == HARD_TASK_BOUND
    }

    def "a spent builder refuses a second request"() {
        given:
        def builder = spentBuilder(slotReservationBuilder())

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static Map alternateSlotFields() {
        def alias = slotCandidate(instance: new InstanceId('reed-boat-instance'))
        [slot: alias, topology: topologyFor(registeredSlots([alias]), [alias])]
    }

    private static Map changedBoundFields() {
        def candidate = slotCandidate()
        def limit = exclusiveLimit(hardTaskBound: HARD_TASK_BOUND.plusNanos(1))
        def registration = slotRegistration(exclusiveLimits: [(candidate.physical()): limit])
        [topology: topologyFor(registration, [candidate])]
    }

    def "configured reservation exchange retains the inclusive #cap unit limit"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * cap
        def topology = topologyBuilder().build()

        when:
        def value = SlotReservationRequest.builder().slot(topology.candidates().first()).destination(destination())
                .topology(topology).windowEnd(ORIGINAL_WINDOW_END).exchange(new ExchangeId(text, bounds)).build()

        then:
        value.exchange().text() == text

        where:
        cap << [32, 257]
    }

    def "configured reservation exchange refuses the first unit over #cap"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * (cap + 1)

        when:
        new ExchangeId(text, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'

        where:
        cap << [32, 257]
    }
}
