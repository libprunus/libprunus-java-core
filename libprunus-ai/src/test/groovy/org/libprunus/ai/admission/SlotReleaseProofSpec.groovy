package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservation
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate

import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.routing.SlotCandidate
import org.libprunus.ai.routing.SlotGeneration
import spock.lang.Specification

class SlotReleaseProofSpec extends Specification {

    def "a never-handed-off proof binds the original candidate with no replacement"() {
        given:
        def original = reservation()

        when:
        def proof = SlotReleaseProof.notHandedOff(original)

        then:
        verifyAll {
            proof.basis() == SlotReleaseBasis.NOT_HANDED_OFF
            proof.original() == original.request().slot()
            proof.appliesTo(original)
            proof.replacement().isEmpty()
        }
    }

    def "a verified finish proof binds the original candidate with no replacement"() {
        given:
        def original = reservation()

        when:
        def proof = SlotReleaseProof.verifiedFinish(original)

        then:
        verifyAll {
            proof.basis() == SlotReleaseBasis.VERIFIED_FINISH
            proof.original() == original.request().slot()
            proof.appliesTo(original)
            proof.replacement().isEmpty()
        }
    }

    def "#factory requires its original reservation and issues no proof without it"() {
        given:
        def missingOriginal = null

        when:
        factory.create(missingOriginal)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Original reservation is required'
        }

        where:
        factory << ReleaseProofFactory.values()
    }

    def "a verified new-generation proof binds the original and retains the later replacement"() {
        given:
        def original = reservation()
        def replacement = new SlotGeneration(original.request().slot().generation().value() + 1)

        when:
        def proof = SlotReleaseProof.verifiedNewGeneration(original, replacement)

        then:
        verifyAll {
            proof.basis() == SlotReleaseBasis.VERIFIED_NEW_GENERATION
            proof.original() == original.request().slot()
            proof.appliesTo(original)
            proof.replacement() == Optional.of(replacement)
        }
    }

    def "a verified new-generation proof refuses #invalid without issuing a proof"() {
        given:

        when:
        SlotReleaseProof.verifiedNewGeneration(original, replacement)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == message
        }

        where:
        invalid                   | original        | replacement || message
        'a missing original'      | null            | new SlotGeneration(slotCandidate().generation().value() + 1) || 'Original reservation is required'
        'a missing replacement'   | reservation()   | null || 'Replacement slot generation is required'
    }

    def "proof equality includes basis, original reservation and replacement, and equal proofs hash equally"() {
        given:
        def original = reservation()
        def differentAlias = reservation(slotCandidate(instance: new InstanceId('reed-boat-instance')))
        def differentId = new SlotReservation(new SlotReservationId('reed-boat-reservation'), original.request())
        def next = new SlotGeneration(original.request().slot().generation().value() + 1)
        def later = new SlotGeneration(next.value() + 1)
        def proof = SlotReleaseProof.verifiedNewGeneration(original, next)
        def equivalent = SlotReleaseProof.verifiedNewGeneration(
            new SlotReservation(original.id(), original.request()), new SlotGeneration(next.value()))
        def differentOriginal = SlotReleaseProof.verifiedNewGeneration(differentAlias, next)
        def differentReservation = SlotReleaseProof.verifiedNewGeneration(differentId, next)
        def differentReplacement = SlotReleaseProof.verifiedNewGeneration(original, later)
        def finish = SlotReleaseProof.verifiedFinish(original)
        def notHandedOff = SlotReleaseProof.notHandedOff(original)

        when:
        def equal = proof.equals(equivalent)
        def sameOriginal = proof.equals(differentOriginal)
        def sameReservation = proof.equals(differentReservation)
        def sameReplacement = proof.equals(differentReplacement)
        def sameBasis = finish.equals(notHandedOff)
        def sameType = proof.equals(original)

        then:
        verifyAll {
            equal
            proof.hashCode() == equivalent.hashCode()
            !sameOriginal
            !sameReservation
            !sameReplacement
            !sameBasis
            !sameType
        }
    }

    private static SlotReservation reservation(SlotCandidate candidate = slotCandidate()) {
        new SlotReservation(new SlotReservationId('paper-kite-reservation'), slotReservation(slot: candidate))
    }

    private enum ReleaseProofFactory {
        NOT_HANDED_OFF,
        VERIFIED_FINISH

        SlotReleaseProof create(SlotReservation reservation) {
            switch (this) {
                case NOT_HANDED_OFF: return SlotReleaseProof.notHandedOff(reservation)
                case VERIFIED_FINISH: return SlotReleaseProof.verifiedFinish(reservation)
            }
            throw new AssertionError(this)
        }
    }
}
