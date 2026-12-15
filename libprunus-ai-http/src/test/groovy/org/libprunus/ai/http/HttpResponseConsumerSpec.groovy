package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.ISO_8859_1
import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestScheduler.ORIGIN
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.protocol.TransportExchange.ReceiveStop.*
import static org.libprunus.ai.protocol.TransportSubmission.RetryAfterInspection.INSPECT
import static org.libprunus.ai.protocol.TransportSubmission.RetryAfterInspection.OMIT
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSONL
import static org.libprunus.ai.wire.ReceiveBoundary.Format.SSE
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.INVALID
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.STOP

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.function.LongSupplier
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.outcome.RetryAfter
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.wire.ReceiveBoundary
import spock.lang.Specification

class HttpResponseConsumerSpec extends Specification {

    def "the original route selects #scenario Retry-After handling at the same HTTP status"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = policy == null ? data.original() : data.original(retryAfterInspection: policy)
        data.peer.reply(response(429, fields))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            data.heads.size() == 1
            def head = data.heads.first()
            head.status() == 429
            head.observedAt() == ORIGIN
            def observed = head.retryAfter().orElse(null)
            observed?.class == expectedType
            if (expectedType == RetryAfter.Valid) {
                observed == new RetryAfter.Valid(Duration.ofSeconds(2))
            } else if (expectedType == RetryAfter.TooLarge) {
                observed.original().fieldValue() == '09223372036854775808'
            }
            data.peer.requests.size() == 1
        }

        cleanup:
        data?.close()

        where:
        scenario          | policy  | fields                                            || expectedType
        'valid'           | INSPECT | 'rEtRy-AfTeR: Fri, 02 Jan 2026 03:04:07 GMT\r\n' || RetryAfter.Valid
        'missing'         | INSPECT | ''                                                || RetryAfter.Missing
        'duplicate'       | INSPECT | 'Retry-After: 2\r\nretry-after: 2\r\n'           || RetryAfter.Invalid
        'over-range'      | INSPECT | 'Retry-After: 09223372036854775808\r\n'            || RetryAfter.TooLarge
        'explicit omit'   | OMIT    | 'rEtRy-AfTeR: Fri, 02 Jan 2026 03:04:07 GMT\r\n' || null
        'default omit'    | null    | 'rEtRy-AfTeR: Fri, 02 Jan 2026 03:04:07 GMT\r\n' || null
    }

    def "the effective header representation is charged before a head or body enters the sink"() {
        given:
        def data = new HttpTransportTestData()
        def fields = 'Retry-After: 2\r\nX-Note: café\r\n'
        def complete = fields + 'Content-Length: 2\r\nConnection: close\r\n'
        def effective = ReceptionLimits.builder().headerBytes(complete.getBytes(UTF_8).length - excess).build()
        def sender = data.open(profiles: [data.limit, effective])
        def original = data.original()
        data.peer.reply(response(429, fields))

        when:
        def result = data.send(sender, original, reception: effective)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            data.heads.size() == (excess == 0 ? 1 : 0)
            result.decodedBytesAdmitted() == (excess == 0 ? 2L : 0L)
            if (excess == 0) {
                data.heads.first().headers().collect { [it.name(), it.value()] }.contains(['Retry-After', '2'])
            } else {
                result.evidence().problems().contains(ObservationProblem.RECEIVE_LIMIT)
                data.records.isEmpty()
            }
        }

        cleanup:
        data?.close()

        where:
        excess << [0, 1]
    }

    def "terminal receive ledger reports #stop against the original exchange and absolute deadline"() {
        given:
        def data = new HttpTransportTestData()
        def input = "1\n22"
        def limit = ReceptionLimits.builder().wireBytes(cap).decodedBytes(cap).build()
        def sender = data.open(profiles: [limit])
        def deadline = data.time.instant().plusSeconds(10)
        def original = data.original(notAfter: deadline)
        data.peer.reply(response(200, 'Content-Encoding: identity\r\n', input))

        when:
        def result = data.send(sender, original, reception: limit, format: JSONL)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            result.notAfter() == Optional.of(deadline)
            result.executeEntered()
            result.receiveStop() == Optional.of(stop)
            result.wireBytesAdmitted() == cap
            result.decodedBytesAdmitted() == cap
            result.recordsAdmitted() == admitted.size()
            data.records.collect { new String(it.data().toArray(), UTF_8) } == admitted
            data.peer.requests.size() == 1
        }

        cleanup:
        data?.close()

        where:
        cap || stop         | admitted
        4L  || VERIFIED_EOF | ['1', '22']
        3L  || BUDGET_STOP  | ['1']
    }

    def "a typed SSE sink receives its selected event and stops before its neighbor"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def delivered = []
        def callbacks = [
            head: { TransportExchange.ResponseHead ignored -> ACCEPT },
            record: { ReceiveBoundary.ReceivedRecord record ->
                delivered << [record.eventName(), new String(record.data().toArray(), UTF_8)]
                STOP
            }
        ] as TransportExchange.ResponseSink
        data.peer.reply { OutputStream output ->
            output.write(('HTTP/1.1 200 Test\r\nContent-Type: text/event-stream\r\n' +
                'Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n').getBytes(ISO_8859_1))
            ['event: select', 'ed\r\ndata: {"selected":1}\r', '\n\r\nevent: neighbor\ndata: 2\n\n'].each { part ->
                byte[] raw = part.getBytes(UTF_8)
                output.write((Integer.toHexString(raw.length) + '\r\n').getBytes(ISO_8859_1))
                output.write(raw)
                output.write('\r\n'.getBytes(ISO_8859_1))
                output.flush()
            }
            output.write('0\r\n\r\n'.getBytes(ISO_8859_1))
        }

        when:
        def result = data.send(sender, original, format: SSE, sink: callbacks)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            result.recordsAdmitted() == 1
            delivered == [[Optional.of('selected'), '{"selected":1}']]
            data.peer.requests.size() == 1
        }

        cleanup:
        data?.close()
    }

    def 'an invalid record refuses the response without delivering the next record or completing reception'() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def sink = [
            head: { TransportExchange.ResponseHead ignored -> ACCEPT },
            record: { ReceiveBoundary.ReceivedRecord record ->
                data.records.add(record)
                INVALID
            }
        ] as TransportExchange.ResponseSink
        data.peer.reply(response(200, '', '1\n2\n'))

        when:
        def result = data.send(sender, original, format: JSONL, sink: sink)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            result.evidence().problems() == Set.of(ObservationProblem.RESPONSE_INVALID)
            data.records.collect { new String(it.data().toArray(), UTF_8) } == ['1']
            result instanceof TransportExchange.Uncertain
            result.receiveStop().isEmpty()
        }

        cleanup:
        data?.close()
    }

    def "the original total deadline takes precedence over simultaneous body idle expiry"() {
        given:
        def data = new HttpTransportTestData()
        def limit = ReceptionLimits.builder().bodyIdle(Duration.ofSeconds(1)).build()
        def sender = data.open(profiles: [limit])
        def window = ControlledWindow.starting(Duration.ofSeconds(total), data.time::nanoTime as LongSupplier)
        def original = data.original(window: window)
        def headSeen = new CompletableFuture<Void>()
        def releaseBody = new CountDownLatch(1)
        def records = []
        def responseSink = [
            head: { TransportExchange.ResponseHead ignored ->
                headSeen.complete(null)
                ACCEPT
            },
            record: { ReceiveBoundary.ReceivedRecord record ->
                records.add(record)
                ACCEPT
            }
        ] as TransportExchange.ResponseSink
        data.peer.reply { OutputStream output ->
            output.write('HTTP/1.1 200 Test\r\nContent-Length: 2\r\nConnection: close\r\n\r\n'.getBytes(ISO_8859_1))
            output.flush()
            await(releaseBody, 'releaseBody')
            output.write('{}'.getBytes(ISO_8859_1))
        }
        def ticket = sender.tryReserve(original).orElseThrow()

        when:
        def exchange = sender.submit(data.submission(ticket, reception: limit, sink: responseSink).build())
        def completion = exchange.completion().toCompletableFuture()
        await(CompletableFuture.anyOf(headSeen, completion))
        data.time.advance(Duration.ofSeconds(1))
        releaseBody.countDown()
        def result = await(completion)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            headSeen.isDone()
            result.exchange() == original.exchange()
            result.executeEntered()
            result.evidence().problems().contains(ObservationProblem.BODY_IDLE) == bodyIdle
            result.recordsAdmitted() == 0
            records.isEmpty()
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        releaseBody?.countDown()
        data?.close()

        where:
        total || bodyIdle
        1     || false
        2     || true
    }

    def "an unregistered coding is refused before decoded bytes or records reach the sink"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        data.peer.reply(response(status, 'Content-Encoding: x-local-coding\r\n', 'data: {}\n\n'))

        when:
        def result = data.send(sender, original, format: SSE)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            result.evidence().problems().contains(ObservationProblem.RESPONSE_INVALID)
            !(result instanceof TransportExchange.Redirected)
            result.decodedBytesAdmitted() == 0L
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            data.peer.requests.size() == 1
        }

        cleanup:
        data?.close()
        where:
        status << [200, 302]
    }

    def "a sink that stops at the head receives no record and the exchange is still received"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def heads = []
        def delivered = []
        def stopAtHead = [
            head: { TransportExchange.ResponseHead head -> heads << head; STOP },
            record: { ReceiveBoundary.ReceivedRecord record -> delivered << record; ACCEPT }
        ] as TransportExchange.ResponseSink
        data.peer.reply(response(200, '', '{}'))

        when:
        def result = data.send(sender, original, sink: stopAtHead)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            result.recordsAdmitted() == 0
            heads*.status() == [200]
            delivered.isEmpty()
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "closing the exchange inside the head callback discards the body before any record reaches the sink"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def ticket = sender.tryReserve(original).orElseThrow()
        def handle = new CompletableFuture<TransportExchange>()
        def heads = []
        def closingSink = [
            head: { TransportExchange.ResponseHead head ->
                heads << head
                await(handle, 'exchange handle').close()
                ACCEPT
            },
            record: { ReceiveBoundary.ReceivedRecord record -> data.records.add(record); ACCEPT }
        ] as TransportExchange.ResponseSink
        data.peer.reply(response(200, '', '{}'))

        when:
        def exchange = sender.submit(data.submission(ticket, sink: closingSink).build())
        handle.complete(exchange)
        def result = await(exchange.completion().toCompletableFuture())
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.executeEntered()
            result.recordsAdmitted() == 0
            heads*.status() == [200]
            data.records.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        handle?.complete(null)
        data?.close()
    }

    def "a record beyond the record count limit is refused as its bytes arrive"() {
        given:
        def data = new HttpTransportTestData()
        def limit = ReceptionLimits.builder().records(1).build()
        def sender = data.open(profiles: [limit])
        def original = data.original()
        data.peer.reply(response(200, '', '1\n2'))

        when:
        def result = data.send(sender, original, reception: limit, format: JSONL)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.evidence().problems().contains(ObservationProblem.RECEIVE_LIMIT)
            result.recordsAdmitted() == 1
            data.records.collect { new String(it.data().toArray(), UTF_8) } == ['1']
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a pending carriage return at end of stream that would exceed the record byte limit is refused without delivering the record"() {
        given:
        def data = new HttpTransportTestData()
        def limit = ReceptionLimits.builder().recordBytes(4).build()
        def sender = data.open(profiles: [limit])
        def original = data.original()
        data.peer.reply(response(200, '', '1234\r'))

        when:
        def result = data.send(sender, original, reception: limit, format: JSONL)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.evidence().problems().contains(ObservationProblem.RECEIVE_LIMIT)
            result.recordsAdmitted() == 0
            data.records.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a pending carriage return at end of stream after the last permitted record is refused as a record count excess"() {
        given:
        def data = new HttpTransportTestData()
        def limit = ReceptionLimits.builder().records(1).build()
        def sender = data.open(profiles: [limit])
        def original = data.original()
        data.peer.reply(response(200, '', '1\n\r'))

        when:
        def result = data.send(sender, original, reception: limit, format: JSONL)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.evidence().problems().contains(ObservationProblem.RECEIVE_LIMIT)
            result.recordsAdmitted() == 1
            data.records.collect { new String(it.data().toArray(), UTF_8) } == ['1']
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }
}
