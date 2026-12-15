package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.AVAILABLE_BUDGET
import static org.libprunus.ai.admission.fixture.AdmissionTestData.admission
import static org.libprunus.ai.admission.fixture.AdmissionTestData.heldReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.suppliedWindow
import static org.libprunus.ai.admission.fixture.AdmissionTestData.window
import static org.libprunus.ai.credential.fixture.FixtureWorkers.result
import static org.libprunus.ai.credential.fixture.FixtureWorkers.usingWorkers
import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.awaitSignal

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import org.libprunus.ai.admission.fixture.AdmissionRace
import org.libprunus.ai.admission.fixture.TestCancellationSignal
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class HostCallAdmissionConcurrencyIntegrationSpec extends Specification {

    def "simultaneous acquisitions fill the shared pool and deny every contender beyond capacity"() {
        given:
        int capacity = 2
        int contenders = capacity * 2
        def pool = SendCapacityPool.create(capacity)
        def request = admission()
        def originalWindow = window()
        def cancellation = CancellationSignal.none()
        def log = RefusalLogCapture.includingCaseWorkers(RuleRefusal)
        def acquisitions = (1..contenders).collect {
            def host = HostCallAdmission.create(pool)
            return { host.acquire(request, originalWindow, cancellation) } as Callable<AdmissionDecision>
        }

        when:
        def decisions = AdmissionRace.run(acquisitions)
        def grants = decisions.count { decision -> decision instanceof AdmissionDecision.Granted }
        def denials = decisions.count { decision -> decision instanceof AdmissionDecision.Denied }

        then:
        verifyAll {
            grants == capacity
            denials == contenders - capacity
            log.assertRefusals(Collections.nCopies(contenders - capacity, [RefusalRule.CAPACITY.label(), 'admission']))
        }
        cleanup:
        log?.close()
    }

    def "an outstanding reservation can finish while another acquisition is blocked in its cancellation check"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(2))
        def request = admission()
        def outstanding = heldReservation(host, request)
        def checked = new CountDownLatch(1)
        def windowRead = new AtomicBoolean()
        def remaining = CallWindow.Remaining.builder().total(AVAILABLE_BUDGET).build()
        def originalWindow = suppliedWindow {
            windowRead.set(true)
            remaining
        }

        when:
        def acquired = usingWorkers { workers ->
            def releaseCheck = workers.releaseOnClose()
            def cancellation = new TestCancellationSignal()
            cancellation.beforeCheck = {
                if (windowRead.get()) {
                    checked.countDown()
                    awaitSignal(releaseCheck, 'permission to finish the cancellation check')
                }
            } as Runnable
            def acquisition = workers.start('blocked-admission', {
                host.acquire(request, originalWindow, cancellation)
            } as Callable)
            awaitSignal(checked, 'cancellation after the window read')
            def finish = workers.start('finish-existing-reservation', {
                outstanding.finish(ReservationOutcome.FINISHED)
                return null
            } as Callable)
            result(finish)
            releaseCheck.countDown()
            result(acquisition)
        }

        then:
        acquired instanceof AdmissionDecision.Granted
    }
}
