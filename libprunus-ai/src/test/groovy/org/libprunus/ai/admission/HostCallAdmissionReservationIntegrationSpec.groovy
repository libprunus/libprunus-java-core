package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.admission
import static org.libprunus.ai.admission.fixture.AdmissionTestData.heldReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.settledReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.window

import java.time.Instant
import java.time.InstantSource
import org.libprunus.ai.admission.fixture.TestCancellationSignal
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class HostCallAdmissionReservationIntegrationSpec extends Specification {
    private static final Instant DEADLINE = Instant.parse('2031-04-09T12:30:00Z')

    def "an injected wall clock decides admission at the exclusive UTC deadline"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(1), InstantSource.fixed(now))
        def request = admission(notAfter: DEADLINE)

        when:
        def decision = host.acquire(request, window(), CancellationSignal.none())

        then:
        decision.class == expected

        cleanup:
        if (decision instanceof AdmissionDecision.Granted) {
            decision.reservation().close()
        }

        where:
        now                    || expected
        DEADLINE.minusNanos(1) || AdmissionDecision.Granted
        DEADLINE               || AdmissionDecision.Denied
        DEADLINE.plusNanos(1)  || AdmissionDecision.Denied
    }

    def "an expired fixed deadline after acquisition reports #rule and releases provisional capacity"() {
        given:
        def pool = SendCapacityPool.create(1)
        def beforeDeadline = InstantSource.fixed(DEADLINE.minusNanos(1))
        def atDeadline = InstantSource.fixed(DEADLINE)
        def now = beforeDeadline
        int clockReads = 0
        def host = HostCallAdmission.create(pool, {
            clockReads++
            now.instant()
        } as InstantSource)
        def cancellation = new TestCancellationSignal()
        int samples = 0
        int occupiedAtDeadline = 0
        cancellation.beforeCheck = {
            if (++samples == 2) {
                occupiedAtDeadline = pool.occupied
                now = atDeadline
                if (cancel) {
                    cancellation.cancel()
                }
            }
        } as Runnable
        def log = new RefusalLogCapture('org.libprunus.ai')

        when:
        def decision = host.acquire(admission(notAfter: DEADLINE), window(), cancellation)

        then:
        verifyAll {
            decision instanceof AdmissionDecision.Denied
            samples == 2
            clockReads == expectedReads
            occupiedAtDeadline == 1
            pool.occupied == 0
            log.assertRefusal(rule.label(), 'admission')
        }

        cleanup:
        log?.close()

        where:
        cancel || expectedReads | rule
        true   || 1             | RefusalRule.CANCELLATION
        false  || 2             | RefusalRule.WINDOW
    }

    def "pre-cancellation wins over an expired fixed deadline before acquisition"() {
        given:
        def pool = SendCapacityPool.create(1)
        def host = HostCallAdmission.create(pool, InstantSource.fixed(DEADLINE))
        def cancellation = new TestCancellationSignal()
        cancellation.cancel()
        def log = new RefusalLogCapture('org.libprunus.ai')

        when:
        def decision = host.acquire(admission(notAfter: DEADLINE), window(), cancellation)

        then:
        verifyAll {
            decision instanceof AdmissionDecision.Denied
            pool.occupied == 0
            log.assertRefusal(RefusalRule.CANCELLATION.label(), 'admission')
        }

        cleanup:
        log?.close()
    }

    def "closing a dropped reservation releases capacity only once"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(1))
        def request = admission()
        def cancellation = CancellationSignal.none()
        CallReservation dropped = heldReservation(host, request, cancellation)

        when:
        try (dropped) {
        }
        def next = host.acquire(request, window(), cancellation)
        dropped.close()
        def busy = host.acquire(request, window(), cancellation)

        then:
        next instanceof AdmissionDecision.Granted
        busy instanceof AdmissionDecision.Denied

        cleanup:
        if (next instanceof AdmissionDecision.Granted) {
            next.reservation().close()
        }
    }

    def "closing a finished reservation keeps capacity reserved for the next caller"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(1))
        def request = admission()
        def cancellation = CancellationSignal.none()
        def original = settledReservation(host, request, outcome)
        def next = heldReservation(host, request, cancellation)

        when:
        original.close()
        original.finish(outcome)
        def busy = host.acquire(request, window(), cancellation)

        then:
        busy instanceof AdmissionDecision.Denied

        cleanup:
        next?.close()

        where:
        outcome << ReservationOutcome.values()
    }
}
