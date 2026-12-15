package org.libprunus.ai.wire

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSON
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSONL
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.STOP
import static org.libprunus.ai.wire.ReceiveBoundary.State.ENDED
import static org.libprunus.ai.wire.ReceiveBoundary.State.RECEIVE_LIMIT
import static org.libprunus.ai.wire.ReceiveBoundary.State.STOPPED
import static org.libprunus.ai.wire.fixture.WireTestData.buffer
import static org.libprunus.ai.wire.fixture.WireTestData.text

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.catalog.TransportLimits
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class ReceiveLimitsIntegrationSpec extends Specification {
    def "a record at the configured byte limit is delivered in full"() {
        given:
        def incoming = '"' + PROBE + '"'
        def reception = ReceptionLimits.builder().recordBytes(incoming.length()).build()
        def received = []
        def boundary = boundary(new TransportLimits(128L, reception), received)
        def log = new RefusalLogCapture()

        when:
        boundary.acceptWire(buffer(incoming), boundary::acceptDecoded)
        boundary.finish()

        then:
        boundary.state() == ENDED
        received == [incoming]
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "the first excess record byte is refused before delivery and logs the bound"() {
        given:
        def incoming = '"' + PROBE + '"'
        def reception = ReceptionLimits.builder().recordBytes(incoming.length() - 1).build()
        def received = []
        def boundary = boundary(new TransportLimits(128L, reception), received)
        def log = new RefusalLogCapture()

        when:
        boundary.acceptWire(buffer(incoming), boundary::acceptDecoded)
        boundary.finish()

        then:
        boundary.state() == RECEIVE_LIMIT
        received.isEmpty()
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'record bytes', PROBE)

        cleanup:
        log?.close()
    }

    def "a stopped sink receives no second record from the same decoded segment"() {
        given:
        def delivered = []
        def boundary = ReceiveBoundary.open(JSONL, ReceptionLimits.builder().decodedBytes(64).wireBytes(64).records(4).recordBytes(16).build(), { record ->
            delivered << text(record.data())
            STOP
        })

        when:
        boundary.acceptWire(buffer('1\n2\n'), boundary::acceptDecoded)
        boundary.acceptWire(buffer('3\n'), boundary::acceptDecoded)
        boundary.finish()

        then:
        verifyAll {
            boundary.state() == STOPPED
            delivered == ['1']
        }
    }

    private static ReceiveBoundary boundary(TransportLimits transport, List<String> received) {
        ReceiveBoundary.open(JSON, transport.reception(), { record ->
            received.add(text(record.data()))
            ACCEPT
        })
    }
}
