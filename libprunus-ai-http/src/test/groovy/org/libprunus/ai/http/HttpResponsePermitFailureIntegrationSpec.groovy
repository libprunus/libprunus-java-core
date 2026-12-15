package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.CHUNKED_RESPONSE_HEAD
import static org.libprunus.ai.http.fixture.HttpPeer.contentHead
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.ResponseProgress.snapshot
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget
import static org.libprunus.ai.outcome.ObservationProblem.RECEIVE_LIMIT
import static org.libprunus.ai.outcome.ObservationProblem.TRANSPORT_UNKNOWN
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT

import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import org.libprunus.ai.admission.LargeResponsePermit
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.IdlePoolObserver
import org.libprunus.ai.http.fixture.ResponsePermitGate
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class HttpResponsePermitFailureIntegrationSpec extends Specification {

    def "a pause refuses bytes beyond the hard wire allowance and interrupts acquisition"() {
        given:
        def data = new HttpTransportTestData()
        def body = '{"overWireLimit":true}'
        def limits = ReceptionLimits.builder().wireBytes(body.length() - 2).build()
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> 1L }
        def gate = new ResponsePermitGate()
        def sendBody = new CountDownLatch(1)
        def sender = data.open(permits: permits, profiles: [limits])
        def original = data.original()
        def ticket = sender.tryReserve(original).orElseThrow()
        data.peer.reply { OutputStream output ->
            write(output, contentHead(body.length(), true))
            await(sendBody, 'body over the paused receive allowance')
            write(output, body)
        }

        when:
        def exchange = sender.submit(data.submission(ticket, reception: limits).build())
        await(gate.entered, 'permit wait before the oversized body')
        sendBody.countDown()
        def result = await(exchange.completion().toCompletableFuture())
        await(gate.interrupted, 'oversized body interrupting permit acquisition')
        data.peer.drain()

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.evidence().status() == Optional.of(200)
            result.evidence().problems() == [RECEIVE_LIMIT] as Set
            result.wireBytesAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        gate?.cancel()
        sendBody?.countDown()
        data?.close()
    }

    def "an unknown-length offer above remaining Apache credit is staged and replayed after the permit"() {
        given:
        def data = new HttpTransportTestData()
        int prefixBytes = HttpResponseConsumer.RECEIVE_CREDIT - 2
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (long) prefixBytes }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def sendEnd = new CountDownLatch(1)
        def sender = data.open(permits: permits)
        def head = new CompletableFuture<Void>()
        def sink = [head: { ignored -> head.complete(null); ACCEPT }, record: { data.sink().record(it) }] as TransportExchange.ResponseSink
        def original = data.original()
        def ticket = sender.tryReserve(original).orElseThrow()
        data.peer.reply { OutputStream output ->
            write(output, CHUNKED_RESPONSE_HEAD)
            await(sendEnd, 'end of the unknown-length body')
            write(output, '0\r\n\r\n')
        }

        when:
        def exchange = sender.submit(data.submission(ticket, sink: sink).build())
        def completion = exchange.completion().toCompletableFuture()
        await(CompletableFuture.anyOf(head, completion), 'unknown-length response head')
        assert head.isDone()
        def consumer = exchange.@consumer
        def prefix = ByteBuffer.wrap(new byte[prefixBytes])
        def offending = ByteBuffer.wrap(new byte[3])
        withinBudget('controlled Apache consumer offers', {
            consumer.consume(prefix)
            consumer.consume(offending)
            return null
        } as Callable<Void>)
        await(gate.entered, 'permit acquisition after the pause')
        def staged = snapshot(exchange)
        gate.grant(permit)
        sendEnd.countDown()
        def result = await(completion)
        data.peer.drain()

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        1 * permit.close()
        verifyAll {
            prefix.position() == prefixBytes
            offending.position() == 3
            staged.staged == 3
            result instanceof TransportExchange.Received
            result.evidence().problems().isEmpty()
            result.wireBytesAdmitted() == prefixBytes + 3
            result.decodedBytesAdmitted() == prefixBytes + 3
            data.records.collect { it.data().toArray().length }.sum() == prefixBytes + 3
            data.capacityReturnedOnce()
        }

        cleanup:
        gate?.cancel()
        sendEnd?.countDown()
        data?.close()
    }

    def "a #providerFailure permit provider stops the exchange and returns send capacity"() {
        given:
        def data = new HttpTransportTestData()
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> 1L }
        def permit = Mock(LargeResponsePermit)
        def sender = data.open(permits: permits)
        def original = data.original()
        data.peer.reply(contentHead(2))

        when:
        def result = data.send(sender, original)
        data.peer.drain()

        then:
        1 * permits.acquire(_, _) >> {
            if (throwsFailure) {
                throw new IllegalStateException('permit provider failure')
            }
            null
        }
        0 * permit.close()
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.evidence().status() == Optional.of(200)
            result.evidence().problems() == [TRANSPORT_UNKNOWN] as Set
            result.wireBytesAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        providerFailure  || throwsFailure
        'throwing'       || true
        'null-returning' || false
    }

    def "expiry from the accepted head stops permit acquisition before the provider is called"() {
        given:
        def data = new HttpTransportTestData()
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> 1L }
        def sender = data.open(permits: permits)
        def original = data.original()
        def sink = [
            head: { TransportExchange.ResponseHead head ->
                data.heads.add(head)
                data.time.advanceMonotonic(original.window().remaining().total())
                ACCEPT
            },
            record: { data.sink().record(it) }
        ] as TransportExchange.ResponseSink
        data.peer.reply(contentHead(2))

        when:
        def result = data.send(sender, original, sink: sink)
        data.peer.drain()

        then:
        0 * permits.acquire(_, _)
        verifyAll {
            original.window().remaining().total().isZero()
            data.heads*.status() == [200]
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.evidence().problems().isEmpty()
            result.wireBytesAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "an original-deadline grant is released once without replay or dispatching the deadline callback"() {
        given:
        def data = new HttpTransportTestData()
        def pool = new IdlePoolObserver(data.peer.origin())
        def body = '{}'
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (body.length() - 1L) }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def sender = data.open(permits: permits)
        def original = data.original()
        def ticket = sender.tryReserve(original).orElseThrow()
        def submission = data.submission(ticket).build()
        data.peer.reply(response(200, '', body, true))

        when:
        def exchange = sender.submit(submission)
        def completion = exchange.completion().toCompletableFuture()
        pool.awaitIdle()
        await(gate.entered, 'permit acquisition before the original deadline')
        data.time.advanceMonotonic(original.window().remaining().total())
        boolean waitingAtDeadline = !completion.isDone()
        gate.grant(permit)
        def result = await(completion)
        closeWithinBudget(exchange)
        boolean capacityReturnedBeforeTeardown = data.capacityReturnedOnce()
        data.closeAndDrain(sender)

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        1 * permit.close()
        verifyAll {
            waitingAtDeadline
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.wireBytesAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            capacityReturnedBeforeTeardown
        }

        cleanup:
        gate?.cancel()
        try {
            pool?.close()
        } finally {
            data?.close()
        }
    }
}
