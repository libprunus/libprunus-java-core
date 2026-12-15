package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.CHUNKED_RESPONSE_HEAD
import static org.libprunus.ai.http.fixture.HttpPeer.chunk
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget
import static org.libprunus.ai.protocol.TransportExchange.ReceiveStop.VERIFIED_EOF
import static org.libprunus.ai.wire.ReceiveBoundary.Format.SSE
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT

import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.function.LongSupplier
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.wire.ReceiveBoundary
import spock.lang.Specification

class HttpResponseStreamingIntegrationSpec extends Specification {
    def "live SSE joins data across CR LF and split CRLF and drops the unterminated remainder"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def firstComplete = new CountDownLatch(1)
        def records = new CopyOnWriteArrayList<ReceiveBoundary.ReceivedRecord>()
        def sink = [
            head: { TransportExchange.ResponseHead head -> data.heads.add(head); ACCEPT },
            record: { ReceiveBoundary.ReceivedRecord record -> records.add(record); firstComplete.countDown(); ACCEPT }
        ] as TransportExchange.ResponseSink
        def beforeSplit = 'event: marked\rdata: {"left":\ndata: 1}\r\r'
        def afterSplit = '\ndata: 2\n\ndata: "unfinished"'
        data.peer.reply { OutputStream output ->
            write(output, CHUNKED_RESPONSE_HEAD + chunk(beforeSplit))
            await(firstComplete, 'completed event ending with CR')
            write(output, chunk(afterSplit) + '0\r\n\r\n')
        }

        when:
        def result = data.send(sender, original, format: SSE, sink: sink)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.receiveStop() == Optional.of(VERIFIED_EOF)
            result.recordsAdmitted() == 2
            result.decodedBytesAdmitted() == beforeSplit.length() + afterSplit.length()
            data.heads.size() == 1
            records.size() == 2
            records*.eventName() == [Optional.of('marked'), Optional.empty()]
            records.collect { new String(it.data().toArray(), UTF_8) } == ['{"left":\n1}', '2']
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        firstComplete?.countDown()
        data?.close()
    }

    def "positive records renew idle until the unchanged total deadline closes a live stream"() {
        given:
        def data = new HttpTransportTestData()
        def idle = Duration.ofSeconds(2)
        def interval = idle.dividedBy(2)
        def total = idle.plus(interval.multipliedBy(2))
        def limit = ReceptionLimits.builder().bodyIdle(idle).build()
        def sender = data.open(profiles: [limit])
        def original = data.original(window: ControlledWindow.starting(total, data.time::nanoTime as LongSupplier))
        def head = new CompletableFuture<Void>()
        def expected = ['1', '2', '3']
        def ready = expected.collect { new CountDownLatch(1) }
        def records = expected.collect { new CompletableFuture<String>() }
        def pending = new CountDownLatch(1)
        def admitted = new CopyOnWriteArrayList<String>()
        def sink = [
            head: { TransportExchange.ResponseHead ignored -> head.complete(null); ACCEPT },
            record: { ReceiveBoundary.ReceivedRecord record ->
                def text = new String(record.data().toArray(), UTF_8)
                admitted.add(text)
                records[admitted.size() - 1].complete(text)
                ACCEPT
            }
        ] as TransportExchange.ResponseSink
        data.peer.reply { OutputStream output ->
            write(output, CHUNKED_RESPONSE_HEAD)
            expected.eachWithIndex { value, index ->
                await(ready[index], "release record ${value}")
                write(output, chunk("data: ${value}\n\n"))
            }
            await(pending, 'release held-open response')
        }
        def ticket = sender.tryReserve(original).orElseThrow()

        when:
        def exchange = sender.submit(data.submission(ticket, reception: limit, format: SSE, sink: sink).build())
        def completion = exchange.completion().toCompletableFuture()
        await(head, 'stream head')
        expected.eachWithIndex { value, index ->
            data.time.advance(interval)
            ready[index].countDown()
            await(CompletableFuture.anyOf(records[index], completion), "admit record ${value}")
            assert records[index].getNow(null) == value
            assert !completion.isDone()
        }
        data.time.advance(interval)
        def result = await(completion, 'original total deadline')
        pending.countDown()
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.recordsAdmitted() == expected.size()
            admitted.size() == expected.size()
            admitted == expected
            !result.evidence().problems().contains(ObservationProblem.BODY_IDLE)
            result.receiveStop() != Optional.of(VERIFIED_EOF)
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        ready?.each { it.countDown() }
        pending?.countDown()
        data?.close()
    }

    def "an empty consumer callback leaves the original body idle deadline in place"() {
        given:
        def data = new HttpTransportTestData()
        def idle = Duration.ofSeconds(2)
        def limit = ReceptionLimits.builder().bodyIdle(idle).build()
        def sender = data.open(profiles: [limit])
        def original = data.original()
        def head = new CompletableFuture<Void>()
        def pending = new CountDownLatch(1)
        def sink = [
            head: { TransportExchange.ResponseHead ignored -> head.complete(null); ACCEPT },
            record: { ReceiveBoundary.ReceivedRecord record -> data.records.add(record); ACCEPT }
        ] as TransportExchange.ResponseSink
        data.peer.reply { OutputStream output ->
            write(output, CHUNKED_RESPONSE_HEAD)
            await(pending, 'release response without body progress')
        }
        def ticket = sender.tryReserve(original).orElseThrow()

        when:
        def exchange = sender.submit(data.submission(ticket, reception: limit, sink: sink).build())
        def completion = exchange.completion().toCompletableFuture()
        await(head, 'idle control head')
        data.time.advance(idle.minusNanos(1))
        // A zero-length HTTP chunk ends the message rather than delivering an empty callback.
        withinBudget('empty callback on the live consumer', {
            exchange.@consumer.consume(ByteBuffer.allocate(0))
            null
        } as Callable<Void>)
        def completeBeforeIdle = completion.isDone()
        data.time.advance(Duration.ofNanos(1))
        def result = await(completion, 'unextended body idle deadline')
        pending.countDown()
        data.closeAndDrain(sender)

        then:
        verifyAll {
            !completeBeforeIdle
            result instanceof TransportExchange.Uncertain
            result.evidence().problems().contains(ObservationProblem.BODY_IDLE)
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        pending?.countDown()
        data?.close()
    }
}
