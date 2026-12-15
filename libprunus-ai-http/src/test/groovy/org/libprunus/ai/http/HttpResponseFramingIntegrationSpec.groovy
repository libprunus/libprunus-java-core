package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.protocol.TransportExchange.ReceiveStop.VERIFIED_EOF
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSON
import static org.libprunus.ai.wire.ReceiveBoundary.Format.SSE
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.STOP

import java.util.concurrent.CopyOnWriteArrayList
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.wire.ReceiveBoundary
import spock.lang.Specification

class HttpResponseFramingIntegrationSpec extends Specification {
    private static final String REFUSAL_BODY = '{"error":"refused"}'

    def "a sink answering JSON for an SSE request reads the refusal envelope as one JSON record"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def requestedFormats = new CopyOnWriteArrayList<ReceiveBoundary.Format>()
        def sink = [
            head: { TransportExchange.ResponseHead head -> data.heads.add(head); ACCEPT },
            record: { ReceiveBoundary.ReceivedRecord record -> data.records.add(record); ACCEPT },
            framing: { TransportExchange.ResponseHead head, ReceiveBoundary.Format requested ->
                requestedFormats.add(requested)
                JSON
            }
        ] as TransportExchange.ResponseSink
        data.peer.reply(response(200, '', REFUSAL_BODY))

        when:
        def result = data.send(sender, data.original(), format: SSE, sink: sink)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.receiveStop() == Optional.of(VERIFIED_EOF)
            result.recordsAdmitted() == 1
            data.heads.size() == 1
            requestedFormats == [SSE]
            data.records.size() == 1
            new String(data.records[0].data().toArray(), UTF_8) == REFUSAL_BODY
            data.capacityReturnedOnce()
        }

        cleanup:
        data.close()
    }

    def "a sink keeping the default framing admits no record from a JSON body under SSE framing"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        data.peer.reply(response(200, '', REFUSAL_BODY))

        when:
        def result = data.send(sender, data.original(), format: SSE)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.receiveStop() == Optional.of(VERIFIED_EOF)
            result.recordsAdmitted() == 0
            data.heads.size() == 1
            data.records.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        data.close()
    }

    def "a sink stopping at the head is never asked for framing and admits no record"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def requestedFormats = new CopyOnWriteArrayList<ReceiveBoundary.Format>()
        def sink = [
            head: { TransportExchange.ResponseHead head -> data.heads.add(head); STOP },
            record: { ReceiveBoundary.ReceivedRecord record -> data.records.add(record); ACCEPT },
            framing: { TransportExchange.ResponseHead head, ReceiveBoundary.Format requested ->
                requestedFormats.add(requested)
                JSON
            }
        ] as TransportExchange.ResponseSink
        data.peer.reply(response(200, '', REFUSAL_BODY))

        when:
        def result = data.send(sender, original, format: SSE, sink: sink)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            result.recordsAdmitted() == 0
            data.heads.size() == 1
            requestedFormats.isEmpty()
            data.records.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        data.close()
    }
}
