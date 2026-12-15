package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.http.fixture.TransportTestWait.stopWorkers
import static org.libprunus.ai.protocol.TransportExchange.NotStartedReason.START_WINDOW_CLOSED
import static org.libprunus.ai.protocol.TransportExchange.NotStartedReason.TOTAL_WINDOW_CLOSED
import static org.libprunus.ai.protocol.TransportSubmission.PreExecuteDecision.ALLOW

import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.LongSupplier
import java.util.function.Supplier
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class SubmissionWindowSpec extends Specification {

    def "a deadline closing at the final pre-execute decision reports zero execute"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def decisions = new AtomicInteger()
        def deadline = data.time.instant().plusNanos(1)
        def original = data.original(notAfter: deadline, preExecute: {
            decisions.incrementAndGet()
            data.time.setUtc(deadline)
            ALLOW
        })

        when:
        def result = data.send(sender, original)
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            result instanceof TransportExchange.NotStarted
            result.reason() == START_WINDOW_CLOSED
            result.notAfter() == Optional.of(deadline)
            result.exchange() == original.exchange()
            result.handoff() instanceof HandoffEvidence.Unproven
            decisions.get() == 1
            !result.executeEntered()
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "the #expired original deadline wins independently of the other clock"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def decisions = new AtomicInteger()
        def deadline = data.time.instant().plusSeconds(absoluteSeconds)
        def window = ControlledWindow.starting(Duration.ofSeconds(totalSeconds), data.time::nanoTime as LongSupplier)
        def original = data.original(window: window, notAfter: deadline, preExecute: {
            decisions.incrementAndGet()
            ALLOW
        })
        def ticket = sender.tryReserve(original).orElseThrow()
        def submission = data.submission(ticket).build()

        when:
        data.time.advance(Duration.ofSeconds(1))
        def result = await(sender.submit(submission).completion().toCompletableFuture())
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.NotStarted
            result.reason() == reason
            result.exchange() == original.exchange()
            result.notAfter() == Optional.of(deadline)
            !result.executeEntered()
            decisions.get() == 0
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        expired                  | totalSeconds | absoluteSeconds || reason
        'monotonic total'        | 1            | 3               || TOTAL_WINDOW_CLOSED
        'absolute start'         | 3            | 1               || START_WINDOW_CLOSED
        'start at a shared edge' | 1            | 1               || START_WINDOW_CLOSED
    }

    def "a paused UTC sample uses the earlier side of the monotonic bracket to fence execute"() {
        given:
        def data = new HttpTransportTestData()
        def sampling = new CompletableFuture<Void>()
        def resume = new CountDownLatch(1)
        def pauseNext = new AtomicBoolean()
        def workers = Executors.newVirtualThreadPerTaskExecutor()
        def sender = data.open(utc: {
            if (pauseNext.compareAndSet(true, false)) {
                sampling.complete(null)
                await(resume, 'resume')
            }
            data.time.instant()
        } as InstantSource)
        def decisions = new AtomicInteger()
        def deadline = data.time.instant().plusSeconds(2)
        def original = data.original(notAfter: deadline, preExecute: { decisions.incrementAndGet(); ALLOW })
        def ticket = sender.tryReserve(original).orElseThrow()
        def submission = data.submission(ticket).build()

        when:
        pauseNext.set(true)
        def completed = CompletableFuture.supplyAsync({
            await(sender.submit(submission).completion().toCompletableFuture())
        } as Supplier<TransportExchange.Result>, workers)
        await(CompletableFuture.anyOf(sampling, completed))
        data.time.advanceMonotonic(Duration.ofSeconds(2))
        resume.countDown()
        def result = await(completed)
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            sampling.isDone()
            data.time.instant().isBefore(deadline)
            result instanceof TransportExchange.NotStarted
            result.reason() == START_WINDOW_CLOSED
            result.notAfter() == Optional.of(deadline)
            result.exchange() == original.exchange()
            !result.executeEntered()
            decisions.get() == 0
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        resume?.countDown()
        try {
            stopWorkers(workers)
        } finally {
            data?.close()
        }
    }

    def "monotonic wrap preserves the remaining original total through exact expiry"() {
        given:
        def data = new HttpTransportTestData()
        data.time.advanceMonotonic(Duration.ofNanos(Long.MAX_VALUE - 2))
        def sender = data.open()
        def decisions = new AtomicInteger()
        def deadline = data.time.instant().plusSeconds(2)
        def window = ControlledWindow.starting(Duration.ofNanos(4), data.time::nanoTime as LongSupplier)
        def original = data.original(window: window, notAfter: deadline,
            preExecute: { decisions.incrementAndGet(); ALLOW })
        def ticket = sender.tryReserve(original).orElseThrow()
        def submission = data.submission(ticket).build()

        when:
        data.time.advance(Duration.ofNanos(3))
        def remainingAcrossWrap = window.remaining().total()
        data.time.advance(Duration.ofNanos(1))
        def result = await(sender.submit(submission).completion().toCompletableFuture())
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            data.time.nanoTime() == Long.MIN_VALUE + 1
            remainingAcrossWrap == Duration.ofNanos(1)
            result instanceof TransportExchange.NotStarted
            result.reason() == TOTAL_WINDOW_CLOSED
            result.exchange() == original.exchange()
            !result.executeEntered()
            decisions.get() == 0
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "the effective start is the earliest of the window start and both absolute samples: #scenario"() {
        given:
        def data = new HttpTransportTestData()
        def window = CallWindow.following({
            CallWindow.Remaining.builder().total(Duration.ofSeconds(10)).start(Duration.ofSeconds(windowStart)).build()
        } as Supplier<CallWindow.Remaining>)
        def original = data.original(window: window, notAfter: data.time.instant().plusSeconds(absolute))
        def submissionWindow = new SubmissionWindow(original, data.time::instant as InstantSource,
            data.time::nanoTime as LongSupplier)

        when:
        def remaining = submissionWindow.remaining()

        then:
        verifyAll {
            remaining.total() == Duration.ofSeconds(10)
            remaining.start() == Optional.of(Duration.ofSeconds(expected))
            submissionWindow.clockStop().isEmpty()
        }

        cleanup:
        data?.close()

        where:
        scenario                           | windowStart | absolute || expected
        'the window start is earlier'      | 2           | 5        || 2
        'the absolute deadline is earlier' | 5           | 2        || 2
        'both are equal'                   | 3           | 3        || 3
    }

    def "a monotonic reading that runs backwards closes both the start and the total window"() {
        given:
        def data = new HttpTransportTestData()
        def original = data.original(notAfter: data.time.instant().plusSeconds(5))
        def submissionWindow = new SubmissionWindow(original, data.time::instant as InstantSource,
            data.time::nanoTime as LongSupplier)

        when:
        data.time.advanceMonotonic(Duration.ofNanos(-1))
        def remaining = submissionWindow.remaining()

        then:
        verifyAll {
            remaining.start() == Optional.of(Duration.ZERO)
            remaining.total() == Duration.ZERO
            submissionWindow.clockStop() == Optional.of(START_WINDOW_CLOSED)
        }

        cleanup:
        data?.close()
    }
}
