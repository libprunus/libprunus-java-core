package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.AVAILABLE_BUDGET
import static org.libprunus.ai.admission.fixture.AdmissionTestData.admission
import static org.libprunus.ai.admission.fixture.AdmissionTestData.heldReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.settledReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.suppliedWindow
import static org.libprunus.ai.admission.fixture.AdmissionTestData.window

import java.time.Duration
import java.time.Instant
import java.time.InstantSource
import org.libprunus.ai.admission.fixture.TestCancellationSignal
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class HostCallAdmissionSpec extends Specification {
    private static final int SINGLE_CALL_CAPACITY = 1

    def "creating admission requires a capacity pool"() {
        given:
        SendCapacityPool missingPool = null

        when:
        HostCallAdmission.create(missingPool)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Capacity pool is required'
    }

    def "acquire refuses a missing #field and leaves capacity available"() {
        given:
        def pool = SendCapacityPool.create(SINGLE_CALL_CAPACITY)
        def host = HostCallAdmission.create(pool)

        when:
        host.acquire(request, callWindow, cancellation)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Request, window and cancellation signal are required'
            pool.occupied == 0
        }

        where:
        field                 | request     | callWindow | cancellation
        'request'             | null        | window()   | CancellationSignal.none()
        'window'              | admission() | null       | CancellationSignal.none()
        'cancellation signal' | admission() | window()   | null
    }

    def "a held reservation prevents an otherwise eligible slot check on the same pool"() {
        given:
        def pool = SendCapacityPool.create(SINGLE_CALL_CAPACITY)
        def ordinary = HostCallAdmission.create(pool)
        def control = HostCallAdmission.create(pool)
        def request = admission()
        def slotCheck = admission(operation: AdmissionOperation.SLOT_CHECK)

        when:
        def granted = ordinary.acquire(request, window(), CancellationSignal.none())
        def whileHeld = control.acquire(slotCheck, window(), CancellationSignal.none())

        then:
        verifyAll {
            granted instanceof AdmissionDecision.Granted
            whileHeld instanceof AdmissionDecision.Denied
        }
    }

    def "#limit denies admission and leaves capacity available"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(SINGLE_CALL_CAPACITY), InstantSource.fixed(Instant.EPOCH))
        def request = admission(requestFields)

        when:
        def expired = host.acquire(request, originalWindow, CancellationSignal.none())
        def fresh = host.acquire(admission(), window(), CancellationSignal.none())

        then:
        verifyAll {
            expired instanceof AdmissionDecision.Denied
            fresh instanceof AdmissionDecision.Granted
        }

        where:
        limit                     | requestFields           | originalWindow
        'an exhausted total'      | [:]                     | window(Duration.ZERO)
        'an exhausted start'      | [:]                     | startWindow(Duration.ZERO)
        'an expired UTC deadline' | [notAfter: Instant.MIN] | window()
    }

    def "an unexpired UTC deadline and positive start allowance permit one grant"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(SINGLE_CALL_CAPACITY), InstantSource.fixed(Instant.EPOCH))
        def request = admission(notAfter: Instant.EPOCH.plusSeconds(1))
        def originalWindow = startWindow(AVAILABLE_BUDGET)

        when:
        def granted = host.acquire(request, originalWindow, CancellationSignal.none())
        def whileHeld = host.acquire(request, originalWindow, CancellationSignal.none())

        then:
        verifyAll {
            granted instanceof AdmissionDecision.Granted
            whileHeld instanceof AdmissionDecision.Denied
        }
    }

    def "a supplier failure on window read #failureRead propagates and leaves capacity available"() {
        given:
        def pool = SendCapacityPool.create(SINGLE_CALL_CAPACITY)
        def host = HostCallAdmission.create(pool)
        def request = admission()
        def failure = new IllegalStateException('Synthetic window failure')
        def live = window().remaining()
        int reads = 0
        def unavailableWindow = suppliedWindow {
            if (++reads == failureRead) {
                throw failure
            }
            live
        }
        def log = new RefusalLogCapture()

        when:
        host.acquire(request, unavailableWindow, CancellationSignal.none())

        then:
        def propagated = thrown(IllegalStateException)
        propagated.is(failure)
        log.events.isEmpty()
        pool.occupied == 0

        cleanup:
        log?.close()

        where:
        failureRead << [1, 2]
    }

    def "a window that expires on its second read denies admission and releases provisional capacity"() {
        given:
        def pool = SendCapacityPool.create(SINGLE_CALL_CAPACITY)
        def host = HostCallAdmission.create(pool)
        def live = window().remaining()
        def expired = window(Duration.ZERO).remaining()
        int reads = 0
        int occupiedDuringRecheck = 0
        def originalWindow = suppliedWindow {
            if (++reads == 1) {
                return live
            }
            occupiedDuringRecheck = pool.occupied
            expired
        }
        def log = new RefusalLogCapture()

        when:
        def denied = host.acquire(admission(), originalWindow, CancellationSignal.none())

        then:
        verifyAll {
            reads == 2
            occupiedDuringRecheck == 1
            denied instanceof AdmissionDecision.Denied
            pool.occupied == 0
            log.assertRefusal(RefusalRule.WINDOW.label(), 'admission')
        }

        cleanup:
        log?.close()
    }

    def "a cancellation check that throws after acquisition propagates its failure and releases capacity"() {
        given:
        def pool = SendCapacityPool.create(SINGLE_CALL_CAPACITY)
        def host = HostCallAdmission.create(pool)
        def failure = new IllegalStateException('Synthetic cancellation failure')
        def checkedWindow = throwingCancellationWindow(failure)

        when:
        host.acquire(admission(), checkedWindow.window, checkedWindow.signal)

        then:
        def emitted = thrown(IllegalStateException)
        emitted.is(failure)
        pool.occupied == 0
    }

    def "pre-cancellation denies admission before reading the window or consuming capacity"() {
        given:
        def pool = SendCapacityPool.create(SINGLE_CALL_CAPACITY)
        def host = HostCallAdmission.create(pool)
        def cancellation = new TestCancellationSignal()
        cancellation.cancel()
        def unreadable = suppliedWindow { throw new AssertionError('Cancelled request read the window') }
        def log = new RefusalLogCapture()

        when:
        def cancelled = host.acquire(admission(), unreadable, cancellation)

        then:
        verifyAll {
            cancelled instanceof AdmissionDecision.Denied
            pool.occupied == 0
            log.assertRefusal(RefusalRule.CANCELLATION.label(), 'admission')
        }

        cleanup:
        log?.close()
    }

    def "cancellation on the second sample takes precedence over expiry and releases provisional capacity"() {
        given:
        def pool = SendCapacityPool.create(SINGLE_CALL_CAPACITY)
        def host = HostCallAdmission.create(pool)
        def cancellation = new TestCancellationSignal()
        def live = window().remaining()
        def expired = window(Duration.ZERO).remaining()
        int samples = 0
        int reads = 0
        int occupiedDuringRecheck = 0
        cancellation.beforeCheck = {
            if (++samples == 2) {
                occupiedDuringRecheck = pool.occupied
                cancellation.cancel()
            }
        } as Runnable
        def checkedWindow = suppliedWindow {
            ++reads == 1 ? live : expired
        }
        def log = new RefusalLogCapture()

        when:
        def denied = host.acquire(admission(), checkedWindow, cancellation)

        then:
        verifyAll {
            denied instanceof AdmissionDecision.Denied
            reads == 1
            samples == 2
            occupiedDuringRecheck == 1
            pool.occupied == 0
            log.assertRefusal(RefusalRule.CANCELLATION.label(), 'admission')
        }

        cleanup:
        log?.close()
    }

    def "cancellation after a grant keeps the reservation active until finish and prevents a further grant on that signal"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(SINGLE_CALL_CAPACITY))
        def request = admission()
        def cancellation = new TestCancellationSignal()
        def granted = heldReservation(host, request, cancellation)

        when:
        cancellation.cancel()
        def beforeFinish = host.acquire(request, window(), CancellationSignal.none())
        granted.finish(ReservationOutcome.NOT_HANDED_OFF)
        def cancelledRetry = host.acquire(request, window(), cancellation)
        def eligible = host.acquire(request, window(), CancellationSignal.none())

        then:
        verifyAll {
            beforeFinish instanceof AdmissionDecision.Denied
            cancelledRetry instanceof AdmissionDecision.Denied
            eligible instanceof AdmissionDecision.Granted
        }
    }

    def "finishing a reservation as #outcome releases capacity once and repeating it preserves the next reservation"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(SINGLE_CALL_CAPACITY))
        def request = admission()
        def cancellation = CancellationSignal.none()
        def original = heldReservation(host, request, cancellation)

        when:
        original.finish(outcome)
        def next = host.acquire(request, window(), cancellation)
        original.finish(outcome)
        def whileHeld = host.acquire(request, window(), cancellation)

        then:
        verifyAll {
            next instanceof AdmissionDecision.Granted
            whileHeld instanceof AdmissionDecision.Denied
        }

        where:
        outcome << ReservationOutcome.values()
    }

    def "a conflicting finish of #conflicting after #settled throws and leaves capacity reserved for the next caller"() {
        given:
        def pool = SendCapacityPool.create(SINGLE_CALL_CAPACITY)
        def host = HostCallAdmission.create(pool)
        def request = admission()
        def original = settledReservation(host, request, settled)
        heldReservation(host, request)

        when:
        original.finish(conflicting)

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'Reservation already finished with a different outcome'
        pool.occupied == 1

        where:
        [settled, conflicting] << conflictingOutcomes()
    }

    def "finishing the active reservation releases capacity after the preceding reservation settled as #settled"() {
        given:
        def pool = SendCapacityPool.create(SINGLE_CALL_CAPACITY)
        def host = HostCallAdmission.create(pool)
        def request = admission()
        def cancellation = CancellationSignal.none()
        settledReservation(host, request, settled)
        def current = heldReservation(host, request, cancellation)

        when:
        current.finish(outcome)

        then:
        pool.occupied == 0

        where:
        [settled, outcome] << conflictingOutcomes()
    }

    private static Map throwingCancellationWindow(IllegalStateException failure) {
        def cancellation = new TestCancellationSignal()
        def checked = suppliedWindow {
            cancellation.beforeCheck = { throw failure } as Runnable
            window().remaining()
        }
        [window: checked, signal: cancellation]
    }

    private static List<List<ReservationOutcome>> conflictingOutcomes() {
        def outcomes = ReservationOutcome.values().toList()
        [outcomes, outcomes].combinations().findAll { settled, conflicting -> settled != conflicting }
    }

    private static CallWindow startWindow(Duration start) {
        suppliedWindow {
            CallWindow.Remaining.builder().total(AVAILABLE_BUDGET).start(start).build()
        }
    }

}
