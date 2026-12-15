package org.libprunus.ai.routing

import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.MAXIMUM_NANOSECOND_DURATION
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withExclusiveEvidenceBytes
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withSlotCandidatesAndExclusiveLimits
import static org.libprunus.ai.construction.fixture.NamedConstructionTestData.configuredExclusiveLimit
import static org.libprunus.ai.routing.fixture.RoutingTestData.HARD_TASK_BOUND
import static org.libprunus.ai.routing.fixture.RoutingTestData.bytes
import static org.libprunus.ai.routing.fixture.RoutingTestData.candidateAt
import static org.libprunus.ai.routing.fixture.RoutingTestData.exclusiveLimit
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidates
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistration
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistrationBuilder

import java.time.Duration
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.InstanceId
import spock.lang.Specification

class SlotRegistrationSpec extends Specification {

    def "registration freezes candidate and exclusive-limit collections at their caps"() {
        given:
        def candidates = slotCandidates(candidateCap)
        def limits = limits(limitCap)
        def candidate = candidates.first()
        def limit = limits[candidate.physical()]

        when:
        def registration = slotRegistrationBuilder([candidates: candidates, exclusiveLimits: limits], Set.of(), construction, bounds).build()
        candidates.clear()
        limits.clear()

        then:
        verifyAll {
            registration.candidates().size() == candidateCap
            registration.candidates().contains(candidate)
            registration.exclusiveLimits().size() == limitCap
            registration.exclusiveLimits().get(candidate.physical()) == limit
        }

        where:
        construction                      | candidateCap | limitCap
        ConstructionEntryPoint.DEFAULT    | 1_024        | 1_024
        ConstructionEntryPoint.CONFIGURED | 3            | 2
        ConstructionEntryPoint.CONFIGURED | 1_026        | 1_025
        bounds = withSlotCandidatesAndExclusiveLimits(candidateCap, limitCap)
    }

    def "registration refuses #invalid without issuing registry evidence"() {
        given:

        when:
        slotRegistration(overrides)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        invalid                           | overrides || message
        'too many candidates'             | [candidates: slotCandidates(PROFILE.slotCandidates() + 1)] || 'Too many slot candidates'
        'too many physical keys'          | [exclusiveLimits: limits(PROFILE.exclusiveLimits() + 1)] || 'Too many exclusive limits'
        'a null candidate'                | [candidates: [slotCandidate(), null] as Set] || 'Invalid slot candidate'
        'a foreign candidate'             | [candidates: [slotCandidate(), 'foreign'] as Set] || 'Invalid slot candidate'
        'a null limit'                    | [exclusiveLimits: [(slotCandidate().physical()): null]] || 'Invalid exclusive slot limit'
        'a foreign limit'                 | [exclusiveLimits: [(slotCandidate().physical()): 'foreign']] || 'Invalid exclusive slot limit'
        'a limit for an unregistered key' | [exclusiveLimits: [(candidateAt(2).physical()): exclusiveLimit()]] || 'Exclusive limits require registered physical slots'
    }

    def "registration requires #field before issuing registry evidence"() {
        given:
        def builder = slotRegistrationBuilder([:], Set.of(field))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        field || message
        'candidates' || 'Slot candidates are required'
        'exclusiveLimits' || 'Exclusive limits are required'
    }

    def "exclusive evidence retains the maximum byte count and the largest supported durations"() {
        given:
        def evidence = bytes(new byte[PROFILE.exclusiveEvidenceBytes()])
        def candidate = slotCandidate()

        when:
        def limit = exclusiveLimit([
            evidence: evidence, hardTaskBound: MAXIMUM_NANOSECOND_DURATION,
            serverTaskLimit: MAXIMUM_NANOSECOND_DURATION
        ])
        def registration = slotRegistration(exclusiveLimits: [(candidate.physical()): limit])
        def frozen = registration.exclusiveLimits()[candidate.physical()]

        then:
        verifyAll {
            frozen.evidence() == evidence
            frozen.hardTaskBound() == MAXIMUM_NANOSECOND_DURATION
            frozen.serverTaskLimit() == MAXIMUM_NANOSECOND_DURATION
        }
    }

    def "exclusive evidence refuses #invalid before issuing an exclusive registration"() {
        given:
        def candidate = slotCandidate()

        when:
        def limit = exclusiveLimit(overrides)
        slotRegistration(exclusiveLimits: [(candidate.physical()): limit])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        invalid                          | overrides || message
        'missing evidence'               | [evidence: null] || 'Invalid exclusive slot evidence'
        'empty evidence'                 | [evidence: bytes(new byte[0])] || 'Invalid exclusive slot evidence'
        'evidence over the byte cap'     | [evidence: bytes(new byte[PROFILE.exclusiveEvidenceBytes() + 1])] || 'Invalid exclusive slot evidence'
        'zero hard bound'                | [hardTaskBound: Duration.ZERO] || 'Hard task bound must be positive'
        'hard bound over the time cap'   | [hardTaskBound: FIRST_OVERFLOWING_DURATION] || 'Hard task bound exceeds the nanosecond range'
        'zero server limit'              | [serverTaskLimit: Duration.ZERO] || 'Server task limit must be positive'
        'server limit over the time cap' | [serverTaskLimit: FIRST_OVERFLOWING_DURATION] || 'Server task limit exceeds the nanosecond range'
        'server limit above hard bound'  | [serverTaskLimit: HARD_TASK_BOUND.plusNanos(1)] || 'Exclusive limits must cover queueing and execution'
        'zero prediction bound'          | [maximumPredictedTokens: 0] || 'Exclusive limits must cover queueing and execution'
    }

    private static Map limits(int count) {
        def limit = exclusiveLimit()
        slotCandidates(count).collectEntries { candidate -> [(candidate.physical()): limit] }
    }

    def "exclusive evidence retains the selected #cap byte cap"() {
        given:
        def bounds = withExclusiveEvidenceBytes(cap)
        def evidence = bytes(new byte[cap])

        when:
        def limit = configuredExclusiveLimit(bounds, [hardTaskBound: HARD_TASK_BOUND, maximumPredictedTokens: 8,
            serverTaskLimit: HARD_TASK_BOUND, evidence: evidence])

        then:
        limit.evidence() == evidence

        where:
        cap << [8, 16_385]
    }

    def "exclusive evidence refuses the first byte over the selected #cap byte cap"() {
        given:
        def bounds = withExclusiveEvidenceBytes(cap)
        def evidence = bytes(new byte[cap + 1])

        when:
        configuredExclusiveLimit(bounds, [hardTaskBound: HARD_TASK_BOUND, maximumPredictedTokens: 8,
            serverTaskLimit: HARD_TASK_BOUND, evidence: evidence])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid exclusive slot evidence'

        where:
        cap << [8, 16_385]
    }

    def "slot registration equality compares #scenario by value"() {
        given:
        def original = comparisonSlotRegistration([:])
        def compared = changes?.with { row -> comparisonSlotRegistration(row) }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'candidates' | [candidates: Set.of(slotCandidate(), slotCandidate(instance: new InstanceId('other-instance')))] || false
        'exclusive limits' | [exclusiveLimits: [(slotCandidate().physical()): exclusiveLimit(maximumPredictedTokens: 9)]] || false
        'null' | null || false
    }

    private static SlotRegistration comparisonSlotRegistration(Map changes) {
        slotRegistrationBuilder(changes).build()
    }

    def "exclusive slot limit equality compares #scenario by value"() {
        given:
        def original = exclusiveLimit()
        def compared = changes?.with { row -> exclusiveLimit(row) }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'hard task bound' | [hardTaskBound: HARD_TASK_BOUND.plusNanos(1)] || false
        'prediction bound' | [maximumPredictedTokens: 9] || false
        'server task limit' | [serverTaskLimit: HARD_TASK_BOUND.minusNanos(1)] || false
        'evidence' | [evidence: bytes([1] as byte[])] || false
        'null' | null || false
    }
}
