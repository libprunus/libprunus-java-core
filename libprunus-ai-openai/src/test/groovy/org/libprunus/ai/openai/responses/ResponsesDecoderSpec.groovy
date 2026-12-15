package org.libprunus.ai.openai.responses

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.BATCH_ROUTE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.registration
import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonOutput
import java.time.Instant
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.outcome.ReceivedHeaders
import org.libprunus.ai.protocol.ProtocolCompiler
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.wire.ReceiveBoundary
import org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition
import spock.lang.Specification

class ResponsesDecoderSpec extends Specification {
    private static final String JSON_BODY = JsonOutput.toJson(envelope())
    private static final List JSON_HEADER = [['Content-Type', 'application/json']]

    def "the response head is accepted once and a repeated head is refused"() {
        given:
        def decoder = openDecoder(Delivery.SINGLE)

        when:
        def first = decoder.head(head(JSON_HEADER))
        def second = decoder.head(head(JSON_HEADER))

        then:
        verifyAll {
            first == RecordDisposition.ACCEPT
            second == RecordDisposition.STOP
        }
    }

    def "a JSON content type head lets records through while a head without any content type is refused and blocks them"() {
        given:
        def decoder = openDecoder(Delivery.SINGLE)
        def record = received(JSON_BODY)

        when:
        def disposition = decoder.head(head(headers))
        def afterwards = decoder.record(record)

        then:
        verifyAll {
            disposition == expected
            afterwards == recordDisposition
        }

        where:
        headers     || expected                || recordDisposition
        JSON_HEADER || RecordDisposition.ACCEPT || RecordDisposition.ACCEPT
        []          || RecordDisposition.STOP   || RecordDisposition.STOP
    }

    def "a batch delivery decoder refuses to take a response head"() {
        given:
        def plan = ProtocolCompiler.compile([OpenAi.protocols()], [registration(BATCH_ROUTE, Optional.empty())], PROFILE)
            .plans().first()
        def decoder = plan.openDecoder(EXCHANGE, BATCH_ROUTE)

        when:
        decoder.head(head(JSON_HEADER))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Unsupported Responses delivery'
    }

    def "a record arriving before an accepted head or after a refused head is refused"() {
        given:
        def decoder = openDecoder(Delivery.SINGLE)
        def record = received(JSON_BODY)
        if (refuseHead) {
            decoder.head(head([]))
        }

        when:
        def disposition = decoder.record(record)

        then:
        disposition == RecordDisposition.STOP

        where:
        refuseHead << [false, true]
    }

    private static openDecoder(Delivery delivery) {
        def prepared = prepare(delivery: delivery)
        prepared.route().plan().openDecoder(EXCHANGE, prepared.route().operation())
    }

    private static TransportExchange.ResponseHead head(List headers) {
        def received = ReceivedHeaders.builder(RECEPTION)
        headers.each { name, value -> received.accept(name, value) }
        TransportExchange.ResponseHead.builder(PROFILE).status(200)
            .headers(received.build()).observedAt(Instant.EPOCH).build()
    }

    private static ReceiveBoundary.ReceivedRecord received(String wire) {
        def captured = []
        def boundary = ReceiveBoundary.open(ReceiveBoundary.Format.JSON, RECEPTION) { record ->
            captured << record
            RecordDisposition.ACCEPT
        }
        boundary.acceptWire(bytes(wire).asReadOnlyBuffer(), boundary::acceptDecoded)
        boundary.finish()
        captured.first()
    }
}
