package org.libprunus.ai.routing

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withSlotCandidates
import static org.libprunus.ai.routing.fixture.RoutingTestData.HARD_TASK_BOUND
import static org.libprunus.ai.routing.fixture.RoutingTestData.exclusiveLimit
import static org.libprunus.ai.routing.fixture.RoutingTestData.registeredSlots
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidates
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistration
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyBuilder

import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.identity.InstanceId
import spock.lang.Specification

class SlotTopologySpec extends Specification {

    def "exclusive topology freezes the maximum candidate count and derives a bound for each physical key"() {
        given:
        def supplied = slotCandidates(PROFILE.slotCandidates()).toList()
        def registration = registeredSlots(supplied)
        def expectedBounds = registration.exclusiveLimits().collectEntries { physical, limit ->
            [(physical): limit.hardTaskBound()]
        }
        def original = supplied.toList()

        when:
        def topology = topologyBuilder([registration: registration, candidates: supplied]).build()
        supplied.clear()

        then:
        verifyAll {
            def mode = topology.mode()
            int candidateCount = topology.candidates().size()
            boolean candidatesMatch = topology.candidates() == original
            int boundCount = topology.hardTaskBounds().size()
            int expectedBoundCount = expectedBounds.size()
            boolean boundsMatch = topology.hardTaskBounds() == expectedBounds
            mode == SlotMode.EXCLUSIVE
            candidateCount == PROFILE.slotCandidates()
            candidatesMatch
            boundCount == expectedBoundCount
            boundsMatch
        }
    }

    def "independent candidate and physical identities retain the registered exclusive authority"() {
        given:
        def registered = slotCandidate()
        def physical = new PhysicalSlot(new BackendId(registered.physical().backend().text()), registered.physical().number())
        def equivalent = slotCandidate(instance: new InstanceId(registered.instance().text()), physical: physical,
            generation: new SlotGeneration(registered.generation().value()))
        def sibling = new PhysicalSlot(physical.backend(), physical.number() + 1)
        def builder = topologyBuilder(registration: registeredSlots([registered]), candidates: [equivalent])

        when:
        def topology = builder.build()

        then:
        topology.candidates() == [registered]
        topology.hardTaskBounds().get(physical) == HARD_TASK_BOUND
        !topology.hardTaskBounds().containsKey(sibling)
    }

    def "the derived bound map cannot be modified through the topology"() {
        given:
        def topology = topologyBuilder().build()
        def physical = topology.candidates().first().physical()

        when:
        topology.hardTaskBounds().remove(physical)

        then:
        thrown(UnsupportedOperationException)
        topology.hardTaskBounds().get(physical) == HARD_TASK_BOUND
    }

    def "affinity topology has no exclusive bounds"() {
        given:
        def builder = topologyBuilder(mode: SlotMode.AFFINITY)

        when:
        def topology = builder.build()

        then:
        verifyAll {
            topology.mode() == SlotMode.AFFINITY
            topology.candidates().size() == 1
            topology.hardTaskBounds().isEmpty()
        }
    }

    def "exclusive topology refuses a #field candidate mismatch without freezing the selection"() {
        given:
        def candidate = slotCandidate(overrides)

        when:
        topologyBuilder(candidates: [candidate]).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Slot topology contains an unregistered candidate'

        where:
        field        | overrides
        'instance'   | [instance: new InstanceId('reed-boat-instance')]
        'backend'    | [physical: new PhysicalSlot(new BackendId('reed-boat-backend'), 1)]
        'slot'       | [physical: new PhysicalSlot(slotCandidate().physical().backend(), 0)]
        'generation' | [generation: new SlotGeneration(slotCandidate().generation().value() + 1)]
    }

    def "exclusive topology refuses #invalid without issuing a topology"() {
        given:

        when:
        topologyBuilder(overrides).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        invalid                        | overrides || message
        'a null candidate'             | [candidates: [slotCandidate(), null]] || 'Invalid slot candidate'
        'a foreign candidate'          | [candidates: [slotCandidate(), 'foreign']] || 'Invalid slot candidate'
        'a candidate list over the cap' | [candidates: [slotCandidate()] * (PROFILE.slotCandidates() + 1)] || 'Too many slot candidates'
        'an affinity-only candidate'   | [registration: slotRegistration(exclusiveLimits: [:])] || 'Exclusive slots require a registered hard task bound'
        'an explicit null mode'        | [mode: null] || 'Slot topology fields must be non-null'
    }

    def "topology requires #field before issuing a snapshot"() {
        given:
        def builder = topologyBuilder([:], [field] as Set)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        field || message
        'registration' || 'Slot registration is required'
        'mode' || 'Slot mode is required'
        'candidates' || 'Slot candidates are required'
    }

    def "a spent topology builder refuses a second snapshot"() {
        given:
        def builder = spentBuilder(topologyBuilder())

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    def "configured affinity topology retains #cap candidates at the selected cap"() {
        given:
        def bounds = withSlotCandidates(cap)
        def candidates = slotCandidates(cap)
        def selected = new ArrayList<>(candidates)

        when:
        def registered = SlotRegistration.builder(bounds).candidates(candidates).exclusiveLimits(Map.of()).build()
        def topology = SlotTopology.builder(bounds).registration(registered).mode(SlotMode.AFFINITY)
                .candidates(selected).build()

        then:
        topology.candidates() == selected
        topology.hardTaskBounds().isEmpty()

        where:
        cap << [2, 1_025]
    }

    def "slot topology equality compares #scenario by value"() {
        given:
        def original = comparisonTopology([:])
        def compared = changes?.with { row -> comparisonTopology(row) }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'registration' | [registration: registeredSlots([slotCandidate(), candidateWithOtherInstance()])] || false
        'mode' | [mode: SlotMode.EXCLUSIVE] || false
        'candidates' | [candidates: [slotCandidate()]] || false
        'null' | null || false
    }

    def "exclusive topologies with different registered hard task bounds are unequal"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def original = topologyBuilder(registration: registeredSlots([candidate]), mode: SlotMode.EXCLUSIVE,
            candidates: [candidate]).build()
        def raised = HARD_TASK_BOUND.plusSeconds(1)
        def updated = slotRegistration(candidates: [candidate] as Set,
            exclusiveLimits: [(physical): exclusiveLimit(hardTaskBound: raised)])
        def compared = topologyBuilder(registration: updated, mode: SlotMode.EXCLUSIVE, candidates: [candidate]).build()

        when:
        def matches = original.equals(compared)

        then:
        !matches
        !compared.equals(original)
        original.hardTaskBounds() == [(physical): HARD_TASK_BOUND]
        compared.hardTaskBounds() == [(physical): raised]
    }

    private static SlotTopology comparisonTopology(Map changes) {
        topologyBuilder([
            registration: registeredSlots([slotCandidate()]),
            mode: SlotMode.AFFINITY,
            candidates: []
        ] + changes).build()
    }

    private static SlotCandidate candidateWithOtherInstance() {
        slotCandidate(instance: new InstanceId('other-instance'))
    }
}
