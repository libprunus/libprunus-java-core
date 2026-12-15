package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.ISO_8859_1
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.http.fixture.TransportTestWait.stopWorkers
import static org.libprunus.ai.protocol.TransportExchange.NotStartedReason.*
import static org.libprunus.ai.protocol.TransportSubmission.PreExecuteDecision.*

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.clock.CancellationRegistration
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.TransportExchange
import org.slf4j.LoggerFactory
import spock.lang.Specification

class ExchangeSenderLifecycleIntegrationSpec extends Specification {

    def "concurrent reservation of the original handle across senders issues one ticket for its lifetime"() {
        given:
        def left = new HttpTransportTestData()
        def right = new HttpTransportTestData()
        def senders = [left.open(), right.open()]
        def original = left.original()
        def ready = new CountDownLatch(2)
        def start = new CountDownLatch(1)
        def workers = Executors.newVirtualThreadPerTaskExecutor()

        when:
        def choices = senders.collect { sender ->
            workers.submit({
                ready.countDown()
                await(start, 'start')
                sender.tryReserve(original)
            } as Callable)
        }
        await(ready, 'ready')
        start.countDown()
        def issued = choices.collect { await(it, 'reservation worker') }.findAll { it.isPresent() }
        issued.each { it.orElseThrow().close() }
        def spent = senders.every { it.tryReserve(original).isEmpty() }
        left.closeAndDrain(senders[0])
        right.closeAndDrain(senders[1])

        then:
        verifyAll {
            issued.size() == 1
            spent
            left.capacityReturnedOnce()
            right.capacityReturnedOnce()
            left.peer.bytesSeen.get() == 0
            right.peer.bytesSeen.get() == 0
        }

        cleanup:
        start?.countDown()
        try {
            stopWorkers(workers)
        } finally {
            try {
                left?.close()
            } finally {
                right?.close()
            }
        }
    }

    def "capacity refusal leaves the original handle eligible until an issued ticket spends it"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def held = sender.tryReserve(data.original()).orElseThrow()
        def original = data.original()

        when:
        def full = sender.tryReserve(original)
        held.close()
        def issued = sender.tryReserve(original)
        issued.orElseThrow().close()
        def spent = sender.tryReserve(original).isEmpty()
        data.closeAndDrain(sender)

        then:
        verifyAll {
            full.isEmpty()
            spent
            data.capacityReturnedOnce()
            data.peer.bytesSeen.get() == 0
        }

        cleanup:
        data?.close()
    }

    def "a #kind ticket is refused without changing the original claim or either sender's capacity"() {
        given:
        def issuing = new HttpTransportTestData()
        def receiving = foreign ? new HttpTransportTestData() : issuing
        def owner = issuing.open()
        def sender = foreign ? receiving.open() : owner
        def preExecuteCalls = new AtomicInteger()
        def original = issuing.original(request: issuing.request('/issued-ticket'),
            preExecute: { preExecuteCalls.incrementAndGet(); ALLOW })
        def ticket = owner.tryReserve(original).orElseThrow()
        def submission = issuing.submission(ticket).build()
        issuing.peer.reply(response(200))
        def first = foreign ? null : await(owner.submit(submission).completion().toCompletableFuture())
        def guard = receiving.original(request: receiving.request('/unrelated-ticket'))
        def guardTicket = sender.tryReserve(guard).orElseThrow()
        receiving.peer.reply(response(200))
        Logger logger = (Logger) LoggerFactory.getLogger('org.libprunus.ai')
        def events = new ListAppender<ILoggingEvent>()
        events.start()
        logger.addAppender(events)
        def caller = Thread.currentThread().name

        when:
        def refused = await(sender.submit(submission).completion().toCompletableFuture())
        int decisionsAfterRefusal = preExecuteCalls.get()
        def refusedEvents = events.list.findAll {
            it.threadName == caller && it.message == 'Refused by {} ({})'
        }.collect { it.argumentArray.toList() }
        logger.detachAppender(events)
        boolean receiverStillFull = isFull(receiving.capacity)
        boolean ownerStillFull = isFull(issuing.capacity)
        boolean originalStillSpent = owner.tryReserve(original).isEmpty()
        def originalResult = foreign ? await(owner.submit(submission).completion().toCompletableFuture()) : first
        def guardResult = await(sender.submit(receiving.submission(guardTicket).build()).completion().toCompletableFuture())
        closeWithinBudget(sender)
        closeWithinBudget(owner)
        receiving.peer.drain()
        issuing.peer.drain()

        then:
        verifyAll {
            refused instanceof TransportExchange.StoppedBeforeHandoff
            refused.reason() == HandoffStopReason.ADMISSION
            refused.handoff() instanceof HandoffEvidence.Unproven
            !refused.executeEntered()
            decisionsAfterRefusal == (foreign ? 0 : 1)
            preExecuteCalls.get() == 1
            refusedEvents == [[RefusalRule.RESERVATION_MISMATCH.label(), 'send ticket']]
            receiverStillFull
            ownerStillFull
            originalStillSpent
            originalResult instanceof TransportExchange.Received
            originalResult.exchange() == original.exchange()
            guardResult instanceof TransportExchange.Received
            guardResult.exchange() == guard.exchange()
            issuing.peer.requests*.start() == (foreign ?
                ['GET /issued-ticket HTTP/1.1'] : ['GET /issued-ticket HTTP/1.1', 'GET /unrelated-ticket HTTP/1.1'])
            !foreign || receiving.peer.requests*.start() == ['GET /unrelated-ticket HTTP/1.1']
            issuing.capacityReturnedOnce()
            !foreign || receiving.capacityReturnedOnce()
        }

        cleanup:
        logger?.detachAppender(events)
        events?.stop()
        try {
            issuing?.close()
        } finally {
            if (foreign) {
                receiving?.close()
            }
        }

        where:
        kind      || foreign
        'foreign' || true
        'spent'   || false
    }

    def "graceful shutdown fences new reservations and drains a ticket issued before the fence"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def reserved = sender.tryReserve(original).orElseThrow()
        def drainEntered = new CountDownLatch(1)
        def submitAllowed = new CountDownLatch(1)
        def workers = Executors.newVirtualThreadPerTaskExecutor()
        data.peer.reply(response(200))

        when:
        def submitted = workers.submit({
            await(submitAllowed, 'submitAllowed')
            await(sender.submit(data.submission(reserved).build()).completion().toCompletableFuture())
        } as Callable)
        def draining = workers.submit({
            sender.shutdown()
            drainEntered.countDown()
        } as Runnable)
        await(draining, 'draining worker')
        await(drainEntered, 'drainEntered')
        def fresh = sender.tryReserve(data.original())
        def terminatedBeforeSubmit = sender.isTerminated()
        submitAllowed.countDown()
        def result = await(submitted, 'submitted worker')
        def terminated = sender.awaitTermination(BUDGET)
        data.peer.drain()

        then:
        verifyAll {
            fresh.isEmpty()
            !terminatedBeforeSubmit
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            data.peer.requests*.start() == ["GET ${original.request().path()} HTTP/1.1".toString()]
            terminated
            data.capacityReturnedOnce()
        }

        cleanup:
        submitAllowed?.countDown()
        try {
            stopWorkers(workers)
        } finally {
            data?.close()
        }
    }

    def "shutdown after execute waits for the original exchange and returns capacity once"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def received = new CompletableFuture<Void>()
        def finish = new CountDownLatch(1)
        data.peer.reply { OutputStream output ->
            received.complete(null)
            await(finish, 'finish')
            output.write(response(200).getBytes(ISO_8859_1))
        }
        def reserved = sender.tryReserve(original).orElseThrow()

        when:
        def exchange = sender.submit(data.submission(reserved).build())
        def completion = exchange.completion().toCompletableFuture()
        await(CompletableFuture.anyOf(received, completion))
        sender.shutdown()
        def terminatedWithPeerHeld = sender.isTerminated()
        def rejected = sender.tryReserve(data.original())
        finish.countDown()
        def result = await(completion)
        def terminated = sender.awaitTermination(BUDGET)
        data.peer.drain()

        then:
        verifyAll {
            received.isDone()
            !terminatedWithPeerHeld
            rejected.isEmpty()
            result instanceof TransportExchange.Received
            result.executeEntered()
            result.exchange() == original.exchange()
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
            terminated
        }

        cleanup:
        finish?.countDown()
        data?.close()
    }

    def "force close before submit fences the issued ticket and repeats safely"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def reserved = sender.tryReserve(original).orElseThrow()
        def submission = data.submission(reserved).build()
        def closed = new CountDownLatch(1)
        def workers = Executors.newVirtualThreadPerTaskExecutor()

        when:
        def closer = workers.submit({
            closeWithinBudget(sender)
            closed.countDown()
        } as Runnable)
        await(closer, 'closer worker')
        await(closed, 'closed')
        def result = await(sender.submit(submission).completion().toCompletableFuture())
        def terminated = sender.awaitTermination(BUDGET)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.StoppedBeforeHandoff
            result.reason() == HandoffStopReason.CANCELLED
            !result.executeEntered()
            result.exchange() == original.exchange()
            terminated
            sender.tryReserve(original).isEmpty()
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        try {
            stopWorkers(workers)
        } finally {
            data?.close()
        }
    }

    def "cancellation observed before submit fences the original without consuming its pre-execute decision"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def cancelled = new AtomicBoolean()
        def decisions = new AtomicInteger()
        def signal = [
            cancelled: { cancelled.get() },
            onCancel: { Runnable ignored -> {} as CancellationRegistration }
        ] as CancellationSignal
        def original = data.original(cancellation: signal, preExecute: { decisions.incrementAndGet(); ALLOW })
        def ticket = sender.tryReserve(original).orElseThrow()
        def prepared = data.submission(ticket).build()

        when:
        cancelled.set(true)
        def result = await(sender.submit(prepared).completion().toCompletableFuture())
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            result instanceof TransportExchange.StoppedBeforeHandoff
            result.reason() == HandoffStopReason.CANCELLED
            result.exchange() == original.exchange()
            !result.executeEntered()
            decisions.get() == 0
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "closing a submitted exchange awaiting its response makes no second request"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def received = new CompletableFuture<Void>()
        def mayDisconnect = new CountDownLatch(1)
        data.peer.reply { OutputStream ignored ->
            received.complete(null)
            await(mayDisconnect, 'mayDisconnect')
            false
        }
        data.peer.reply(response(200))
        def reserved = sender.tryReserve(original).orElseThrow()

        when:
        def exchange = sender.submit(data.submission(reserved).build())
        def completion = exchange.completion().toCompletableFuture()
        await(CompletableFuture.anyOf(received, completion))
        closeWithinBudget(exchange)
        mayDisconnect.countDown()
        def result = await(completion)
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            received.isDone()
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.executeEntered()
            result.handoff() instanceof HandoffEvidence.Unproven
            data.peer.requests*.start() == ["GET ${original.request().path()} HTTP/1.1".toString()]
            data.capacityReturnedOnce()
        }

        cleanup:
        mayDisconnect?.countDown()
        data?.close()
    }

    def "pre-execute #decision returns #reason with zero original execute and bytes"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def decisions = new AtomicInteger()
        def deadline = data.time.instant().plusSeconds(10)
        def original = data.original(notAfter: deadline, preExecute: {
            decisions.incrementAndGet()
            decision
        })

        when:
        def result = data.send(sender, original)
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            result instanceof TransportExchange.NotStarted
            result.reason() == reason
            result.exchange() == original.exchange()
            result.notAfter() == Optional.of(deadline)
            !result.executeEntered()
            result.handoff() instanceof HandoffEvidence.Unproven
            result.wireBytesAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            result.receiveStop().isEmpty()
            decisions.get() == 1
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        decision    || reason
        CLOSED      || ATTEMPT_CLOSED
        UNAVAILABLE || ATTEMPT_UNAVAILABLE
    }

    def "an eligible pre-execute allow is observed once and yields one original request"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def decisions = new AtomicInteger()
        def original = data.original(preExecute: { decisions.incrementAndGet(); ALLOW })
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.executeEntered()
            result.exchange() == original.exchange()
            decisions.get() == 1
            data.peer.requests*.start() == ["GET ${original.request().path()} HTTP/1.1".toString()]
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "an unused ticket expires at its original deadline without making its handle reusable"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original(notAfter: data.time.instant().plusSeconds(1))
        def held = sender.tryReserve(original).orElseThrow()

        when:
        data.time.advance(Duration.ofSeconds(1))
        def returnedAtDeadline = data.capacityReturnedOnce()
        held.close()
        def spent = sender.tryReserve(original).isEmpty()
        data.closeAndDrain(sender)

        then:
        verifyAll {
            returnedAtDeadline
            data.capacityReturnedOnce()
            spent
            data.peer.bytesSeen.get() == 0
        }

        cleanup:
        data?.close()
    }
    private static boolean isFull(SendCapacityPool pool) {
        def unexpected = pool.tryReserve()
        unexpected.ifPresent { it.close() }
        unexpected.isEmpty()
    }
}
