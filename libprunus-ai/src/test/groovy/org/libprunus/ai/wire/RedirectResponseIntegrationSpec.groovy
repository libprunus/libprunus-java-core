package org.libprunus.ai.wire

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSON
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT
import static org.libprunus.ai.wire.ReceiveBoundary.State.*
import static org.libprunus.ai.wire.fixture.WireTestData.*

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.outcome.ReceivedHeaders
import org.libprunus.ai.outcome.RedirectResponse
import org.libprunus.ai.outcome.TransportEvidence
import spock.lang.Specification

class RedirectResponseIntegrationSpec extends Specification {

    def "redirect reception preserves the exact body and refuses the first excess byte"() {
        given:
        def log = new RefusalLogCapture(ReceiveBoundary.packageName)
        def exchange = new ExchangeId('exchange-original')
        def evidence = TransportEvidence.builder().status(308).build()
        def headers = ReceivedHeaders.builder(ReceptionLimits.builder().build())
            .accept('Location', 'https://example.invalid/next').build()
        int cap = PROBE.length()
        def limits = ReceptionLimits.builder().wireBytes(cap + 1).decodedBytes(cap + 1).records(1)
                .recordBytes(cap).build()
        def responses = []
        def boundary = ReceiveBoundary.open(JSON, limits, { record ->
            responses << new RedirectResponse(exchange, 308, headers, record.data(), evidence, limits)
            ACCEPT
        })

        when:
        boundary.acceptWire(buffer(PROBE + 'x' * excess), boundary::acceptDecoded)
        boundary.finish()

        then:
        boundary.state() == state
        responses.collect { it.body() } == bodies
        log.events.collect { it.argumentArray.toList() } == refusals

        cleanup:
        log?.close()

        where:
        excess || state         | bodies | refusals
        0      || ENDED         | [bytes(PROBE)] | []
        1      || RECEIVE_LIMIT | []             | [[RefusalRule.LIMIT_EXCEEDED.label(), 'record bytes']]
    }
}
