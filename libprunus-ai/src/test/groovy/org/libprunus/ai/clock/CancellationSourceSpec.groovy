package org.libprunus.ai.clock

import static org.libprunus.ai.credential.fixture.FixtureWorkers.race
import static org.libprunus.ai.credential.fixture.FixtureWorkers.result
import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.awaitSignal

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.credential.fixture.FixtureWorkers
import spock.lang.Specification

class CancellationSourceSpec extends Specification {
    def "a registered callback runs once and cancellation leaves a separate source live"() {
        given:
        def source = CancellationSource.create()
        def other = CancellationSource.create()
        def ownCalls = new AtomicInteger()
        def otherCalls = new AtomicInteger()
        def own = source.signal().onCancel { ownCalls.incrementAndGet() }
        def unrelated = other.signal().onCancel { otherCalls.incrementAndGet() }

        when:
        source.cancel()
        source.cancel()

        then:
        verifyAll {
            ownCalls.get() == 1
            otherCalls.get() == 0
            source.signal().cancelled()
            !other.signal().cancelled()
        }

        cleanup:
        own?.close()
        unrelated?.close()
    }

    def "registering after cancel calls back before returning"() {
        given:
        def source = CancellationSource.create()
        def calls = new AtomicInteger()
        source.cancel()

        when:
        def registration = source.signal().onCancel { calls.incrementAndGet() }
        int callsAtReturn = calls.get()
        registration.close()
        source.cancel()

        then:
        callsAtReturn == 1
        calls.get() == 1
    }

    def "concurrent registration and cancel notify exactly once"() {
        given:
        def source = CancellationSource.create()
        def calls = new AtomicInteger()

        when:
        def outcomes = race([
            { source.signal().onCancel { calls.incrementAndGet() } } as Callable,
            {
                source.cancel()
                null
            } as Callable
        ])
        outcomes[0].close()
        source.cancel()

        then:
        calls.get() == 1
        source.signal().cancelled()
    }

    def "closing a pending registration during cancel prevents a later callback"() {
        given:
        def source = CancellationSource.create()
        def workers = new FixtureWorkers()
        def entered = new CountDownLatch(1)
        def release = workers.releaseOnClose()
        def first = new AtomicInteger(-1)
        def calls = [new AtomicInteger(), new AtomicInteger()]
        def registrations = (0..1).collect { index ->
            source.signal().onCancel {
                calls[index].incrementAndGet()
                if (first.compareAndSet(-1, index)) {
                    entered.countDown()
                    awaitSignal(release, 'release entered cancellation callback')
                }
            }
        }
        def cancelling = workers.start('cancel with pending callback', {
            source.cancel()
            null
        } as Callable)
        awaitSignal(entered, 'first callback entry')
        int active = first.get()
        int pending = 1 - active

        when:
        registrations[pending].close()
        release.countDown()
        result(cancelling)

        then:
        calls[active].get() == 1
        calls[pending].get() == 0

        cleanup:
        release?.countDown()
        workers?.close()
        registrations?.each { it.close() }
    }

    def "cancel runs the remaining callbacks when multiple callbacks throw"() {
        given:
        def source = CancellationSource.create()
        def failures = [new IllegalStateException('first callback failure'), new IllegalStateException('second callback failure')]
        def order = []
        def registrations = failures.collect { callbackFailure ->
            source.signal().onCancel {
                order.add(callbackFailure)
                throw callbackFailure
            }
        }
        def controlCalls = new AtomicInteger()
        def control = source.signal().onCancel { controlCalls.incrementAndGet() }

        when:
        source.cancel()

        then:
        def failure = thrown(IllegalStateException)
        def runFailures = order.toSet()
        def expectedFailures = failures.toSet()
        assert !runFailures.empty
        assert !expectedFailures.empty
        assert runFailures.size() == expectedFailures.size()
        verifyAll {
            runFailures == expectedFailures
            failure.is(order[0])
            failure.suppressed.toList() == [order[1]]
            controlCalls.get() == 1
            source.signal().cancelled()
        }

        when:
        source.cancel()

        then:
        noExceptionThrown()
        controlCalls.get() == 1

        cleanup:
        registrations?.each { it.close() }
        control?.close()
    }

    def "the #profile registration cap admits equality and refuses one more without retaining it"() {
        given:
        def registrations = []
        def source = switch (profile) {
            case RegistrationProfile.DEFAULT -> CancellationSource.create()
            case RegistrationProfile.LOWERED, RegistrationProfile.RAISED ->
                CancellationSource.create(ConstructionBounds.builder().cancellationRegistrations(cap).build())
        }
        def notified = new AtomicInteger()
        def extra = new AtomicInteger()
        cap.times {
            registrations.add(source.signal().onCancel { notified.incrementAndGet() })
        }

        when:
        source.signal().onCancel { extra.incrementAndGet() }

        then:
        thrown(IllegalArgumentException)
        !source.signal().cancelled()

        when:
        registrations[0].close()
        def replacement = source.signal().onCancel { notified.incrementAndGet() }
        source.cancel()

        then:
        verifyAll {
            notified.get() == cap
            extra.get() == 0
        }

        cleanup:
        registrations?.each { it.close() }
        replacement?.close()

        where:
        profile                     | cap
        RegistrationProfile.LOWERED | 1
        RegistrationProfile.DEFAULT | 1024
        RegistrationProfile.RAISED  | 1025
    }

    def "cancel rethrows the original error shared by callbacks and still runs the remaining registration"() {
        given:
        def source = CancellationSource.create()
        def failure = new AssertionError('Shared callback error')
        def callbacks = new AtomicInteger()
        def independent = new AtomicInteger()
        def registrations = (1..2).collect {
            source.signal().onCancel {
                callbacks.incrementAndGet()
                throw failure
            }
        }
        def control = source.signal().onCancel { independent.incrementAndGet() }

        when:
        source.cancel()

        then:
        def propagated = thrown(AssertionError)
        verifyAll {
            propagated.is(failure)
            propagated.suppressed.length == 0
            callbacks.get() == 2
            independent.get() == 1
            source.signal().cancelled()
        }

        cleanup:
        registrations?.each { it.close() }
        control?.close()
    }

    private enum RegistrationProfile {
        LOWERED, DEFAULT, RAISED
    }
}
