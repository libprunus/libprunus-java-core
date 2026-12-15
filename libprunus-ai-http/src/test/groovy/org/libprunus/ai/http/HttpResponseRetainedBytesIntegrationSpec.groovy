package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.CHUNKED_RESPONSE_HEAD
import static org.libprunus.ai.http.fixture.HttpPeer.chunk
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.ResponseProgress.snapshot
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSONL
import static org.libprunus.ai.wire.ReceiveBoundary.Format.SSE

import java.util.concurrent.CountDownLatch
import org.libprunus.ai.admission.LargeResponsePermit
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.PeerReadEvents
import org.libprunus.ai.http.fixture.ResponsePermitGate
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class HttpResponseRetainedBytesIntegrationSpec extends Specification {

    def "unknown-length #format counts #retainedContent toward the permit threshold"() {
        given:
        def data = new HttpTransportTestData()
        def readEvents = new PeerReadEvents(data.peer)
        int credit = HttpResponseConsumer.RECEIVE_CREDIT
        def fields = eventName.map { "event: ${it}\ndata: ".toString() }.orElse('')
        int prefixFramingBytes = fields.length() - eventName.map { it.length() }.orElse(0)
        def prefix = (fields + recordStart).padRight(credit - prefixEnd.length(), 'x') + prefixEnd
        def crossing = format == JSONL ? ' ' : 'y' * (prefixFramingBytes + 1)
        def framingEnd = format == JSONL ? '\n' : '\n\n'
        def expectedPayload = prefix.substring(fields.length()) + crossing
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (long) credit }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def sendCrossing = new CountDownLatch(1)
        def sendEnd = new CountDownLatch(1)
        def sender = data.open(permits: permits)
        def ticket = sender.tryReserve(data.original()).orElseThrow()
        def submission = data.submission(ticket, format: format, sink: readEvents.observe(sender, data.sink())).build()
        data.peer.reply { OutputStream output ->
            write(output, CHUNKED_RESPONSE_HEAD + chunk(prefix))
            await(sendCrossing, 'framed prefix to reach the receive ledger')
            write(output, chunk(crossing))
            await(sendEnd, 'permit to allow the end of the response')
            write(output, (framingEnd.isEmpty() ? '' : chunk(framingEnd)) + '0\r\n\r\n')
        }

        when:
        def exchange = sender.submit(submission)
        def completion = exchange.completion().toCompletableFuture()
        completion.whenComplete { ignored, failure -> readEvents.readEnabled.countDown() }
        await(readEvents.readEnabled, 'renewed read credit after the framed prefix')
        def beforeCrossing = snapshot(exchange)
        boolean acquiredBeforeCrossing = gate.entered.isDone()
        sendCrossing.countDown()
        await(gate.entered, 'permit acquisition at the framing threshold')
        def paused = snapshot(exchange)
        boolean sinkStillEmpty = data.records.isEmpty()
        gate.grant(permit)
        sendEnd.countDown()
        def result = await(completion)
        boolean exactPayload = data.records.size() == 1 &&
            new String(data.records.first().data().toArray(), UTF_8) == expectedPayload

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        1 * permit.close()
        verifyAll {
            beforeCrossing.decoded == credit
            beforeCrossing.retained == credit - prefixFramingBytes
            beforeCrossing.staged == 0
            !acquiredBeforeCrossing
            paused.decoded >= credit
            paused.retained == paused.decoded - prefixFramingBytes
            paused.retained <= credit
            paused.retained + paused.staged > credit
            sinkStillEmpty
            result instanceof TransportExchange.Received
            result.decodedBytesAdmitted() == prefix.length() + crossing.length() + framingEnd.length()
            result.recordsAdmitted() == 1
            result.receiveStop() == Optional.of(TransportExchange.ReceiveStop.VERIFIED_EOF)
            exactPayload
            data.records*.eventName() == [eventName]
        }

        cleanup:
        gate?.cancel()
        sendCrossing?.countDown()
        sendEnd?.countDown()
        try {
            readEvents?.close()
        } finally {
            data?.close()
        }

        where:
        format | retainedContent               | recordStart | prefixEnd || eventName
        JSONL  | 'a pending carriage return'   | '"'         | '"\r'     || Optional.empty()
        SSE    | 'the data and event type'      | ''          | ''        || Optional.of('token')
    }

}
