package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.CHUNKED_RESPONSE_HEAD
import static org.libprunus.ai.http.fixture.HttpPeer.chunk
import static org.libprunus.ai.http.fixture.HttpPeer.contentHead
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.ResponseProgress.snapshot
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget
import static org.libprunus.ai.outcome.ObservationProblem.RECEIVE_LIMIT
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSONL
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import org.libprunus.ai.admission.LargeResponsePermit
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.admission.PermitResult
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.http.fixture.HttpRefusalEvents
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.IdlePoolObserver
import org.libprunus.ai.http.fixture.PeerReadEvents
import org.libprunus.ai.http.fixture.ResponsePermitGate
import org.libprunus.ai.http.fixture.TransportCancellation
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.wire.ReceiveBoundary
import spock.lang.Specification

class HttpResponsePermitIntegrationSpec extends Specification {

    def "a declared body exactly at the threshold reaches EOF without a permit"() {
        given:
        def data = new HttpTransportTestData()
        def body = '{"atThreshold":true}'
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (long) body.length() }
        def sender = data.open(permits: permits)
        data.peer.reply(response(200, '', body))

        when:
        def result = data.send(sender, data.original())

        then:
        0 * permits.acquire(_, _)
        verifyAll {
            result instanceof TransportExchange.Received
            result.wireBytesAdmitted() == body.length()
            result.receiveStop() == Optional.of(TransportExchange.ReceiveStop.VERIFIED_EOF)
            data.records.collect { new String(it.data().toArray(), UTF_8) } == [body]
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "completed records free decoded space for the next unknown-length chunk"() {
        given:
        def data = new HttpTransportTestData()
        def firstDelivered = new CountDownLatch(1)
        def first = '11\n'
        def second = '22\n'
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (long) first.length() }
        def sender = data.open(permits: permits)
        def sink = [
            head: { TransportExchange.ResponseHead head -> data.heads.add(head); ACCEPT },
            record: { ReceiveBoundary.ReceivedRecord record ->
                data.records.add(record)
                firstDelivered.countDown()
                ACCEPT
            }
        ] as TransportExchange.ResponseSink
        data.peer.reply { OutputStream output ->
            write(output, CHUNKED_RESPONSE_HEAD + chunk(first))
            await(firstDelivered, 'first streamed record delivery')
            write(output, chunk(second) + '0\r\n\r\n')
        }

        when:
        def result = data.send(sender, data.original(), format: JSONL, sink: sink)

        then:
        0 * permits.acquire(_, _)
        verifyAll {
            result instanceof TransportExchange.Received
            result.decodedBytesAdmitted() == first.length() + second.length()
            result.recordsAdmitted() == 2
            result.receiveStop() == Optional.of(TransportExchange.ReceiveStop.VERIFIED_EOF)
            data.records.collect { new String(it.data().toArray(), UTF_8) } == ['11', '22']
        }

        cleanup:
        firstDelivered?.countDown()
        data?.close()
    }

    def "retained decoded bytes and the next chunk together trigger acquisition before delivery"() {
        given:
        def data = new HttpTransportTestData()
        def readEvents = new PeerReadEvents(data.peer)
        int credit = HttpResponseConsumer.RECEIVE_CREDIT
        def prefix = '{"body":"'.padRight(credit, 'b')
        def tail = 'tail"}'
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (long) credit }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def sendTail = new CountDownLatch(1)
        def sender = data.open(permits: permits)
        def ticket = sender.tryReserve(data.original()).orElseThrow()
        def submission = data.submission(ticket, sink: readEvents.observe(sender, data.sink())).build()
        data.peer.reply { OutputStream output ->
            write(output, CHUNKED_RESPONSE_HEAD + chunk(prefix))
            await(sendTail, 'second chunk after the first receive credit')
            write(output, chunk(tail) + '0\r\n\r\n')
        }

        when:
        def exchange = sender.submit(submission)
        def completion = exchange.completion().toCompletableFuture()
        completion.whenComplete { ignored, failure -> readEvents.readEnabled.countDown() }
        await(readEvents.readEnabled, 'renewed read credit after retaining the threshold bytes')
        boolean acquiredAtThreshold = gate.entered.isDone()
        sendTail.countDown()
        await(gate.entered, 'permit acquisition at the next chunk')
        boolean bodyStillPending = !completion.isDone() && data.records.isEmpty()
        gate.grant(permit)
        def result = await(completion)
        boolean exactBodyDelivered = data.records.size() == 1 &&
            new String(data.records.first().data().toArray(), UTF_8) == prefix + tail

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        1 * permit.close()
        verifyAll {
            !acquiredAtThreshold
            bodyStillPending
            result instanceof TransportExchange.Received
            result.decodedBytesAdmitted() == prefix.length() + tail.length()
            result.receiveStop() == Optional.of(TransportExchange.ReceiveStop.VERIFIED_EOF)
            exactBodyDelivered
        }

        cleanup:
        gate?.cancel()
        sendTail?.countDown()
        try {
            readEvents?.close()
        } finally {
            data?.close()
        }
    }

    def "a record limit refusal during staged replay releases the acquired permit exactly once"() {
        given:
        def data = new HttpTransportTestData()
        def pool = new IdlePoolObserver(data.peer.origin())
        def body = '{"tooLarge":true}'
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> 1L }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def limits = ReceptionLimits.builder().recordBytes(body.length() - 1).build()
        def sender = data.open(permits: permits, profiles: [limits])
        def original = data.original()
        def ticket = sender.tryReserve(original).orElseThrow()
        data.peer.reply(response(200, '', body, true))

        when:
        def exchange = sender.submit(data.submission(ticket, reception: limits).build())
        await(gate.entered, 'permit acquisition before staged replay')
        pool.awaitIdle()
        def staged = snapshot(exchange)
        boolean pending = !exchange.completion().toCompletableFuture().isDone()
        gate.grant(permit)
        def result = await(exchange.completion().toCompletableFuture())
        closeWithinBudget(exchange)
        data.closeAndDrain(sender)

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        1 * permit.close()
        verifyAll {
            pending
            staged.staged == body.length()
            staged.wire == 0
            staged.decoded == 0
            staged.records == 0
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.evidence().problems() == Set.of(RECEIVE_LIMIT)
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        gate?.cancel()
        try {
            pool?.close()
        } finally {
            data?.close()
        }
    }

    def "a throwing permit release leaves the original receipt and send capacity intact"() {
        given:
        def data = new HttpTransportTestData()
        def log = new HttpRefusalEvents()
        def body = '{"received":true}'
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> 1L }
        def permit = Mock(LargeResponsePermit)
        def sender = data.open(permits: permits)
        def original = data.original()
        def ticket = sender.tryReserve(original).orElseThrow()
        data.peer.reply(response(200, '', body))

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        def result = await(exchange.completion().toCompletableFuture())
        closeWithinBudget(exchange)
        data.peer.drain()

        then:
        1 * permits.acquire(_, _) >> new PermitResult.Acquired(permit)
        1 * permit.close() >> { throw new IllegalStateException('release-canary') }
        verifyAll {
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            result.receiveStop() == Optional.of(TransportExchange.ReceiveStop.VERIFIED_EOF)
            result.evidence().problems().isEmpty()
            data.records.collect { new String(it.data().toArray(), UTF_8) } == [body]
            log.assertSingle(RefusalRule.RELEASE_DELIVERY_FAILED, 'large response permit')
            data.capacityReturnedOnce()
        }

        cleanup:
        try {
            data?.close()
        } finally {
            log?.close()
        }
    }

    def "caller cancellation while waiting before any body releases a racing permit once"() {
        given:
        def data = new HttpTransportTestData()
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> 1L }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def released = new CountDownLatch(1)
        def cancellation = new TransportCancellation()
        def sender = data.open(permits: permits)
        def original = data.original(cancellation: cancellation)
        def ticket = sender.tryReserve(original).orElseThrow()
        data.peer.reply(contentHead(2))

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        def completion = exchange.completion().toCompletableFuture()
        def attempt = await(gate.entered, 'response permit waiter before any body')
        boolean waiting = !completion.isDone()
        withinBudget('caller cancellation', {
            cancellation.cancel()
            null
        } as Callable<Void>)
        def result = await(completion)
        data.peer.drain()
        await(released, 'racing response permit release')
        boolean capacityReturnedBeforeTeardown = data.capacityReturnedOnce()
        closeWithinBudget(exchange)
        closeWithinBudget(sender)

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal, new PermitResult.Acquired(permit)) }
        1 * permit.close() >> { released.countDown() }
        verifyAll {
            waiting
            attempt.cancellation().is(cancellation)
            attempt.cancellation().cancelled()
            gate.interrupted.count == 0
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.wireBytesAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            data.peer.requests.size() == 1
            capacityReturnedBeforeTeardown
            data.capacityReturnedOnce()
            sender.isTerminated()
        }

        cleanup:
        gate?.cancel()
        data?.close()
    }

    def "the permit port's #decision stops receipt and returns send capacity"() {
        given:
        def data = new HttpTransportTestData()
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> 1L }
        def gate = new ResponsePermitGate()
        def sender = data.open(permits: permits)
        def original = data.original()
        def ticket = sender.tryReserve(original).orElseThrow()
        data.peer.reply(contentHead(2))

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        await(gate.entered, 'permit acquisition before the refusal')
        if (decision instanceof PermitResult.WindowClosed) {
            data.time.advanceMonotonic(original.window().remaining().total())
        }
        gate.decision.complete(decision)
        def result = await(exchange.completion().toCompletableFuture())
        data.peer.drain()

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.executeEntered()
            result.wireBytesAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        gate?.cancel()
        data?.close()

        where:
        decision << [new PermitResult.WindowClosed(), new PermitResult.Cancelled()]
    }
}
