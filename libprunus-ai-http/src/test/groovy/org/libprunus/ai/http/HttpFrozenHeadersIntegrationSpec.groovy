package org.libprunus.ai.http

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpTransportTestData.transportBounds
import static org.libprunus.ai.protocol.TransportSubmission.PreExecuteDecision.ALLOW
import static org.libprunus.ai.wire.HttpMethod.POST

import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.ai.wire.Header
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class HttpFrozenHeadersIntegrationSpec extends Specification {
    private static final int FIELD_CAP = 64
    private static final int COUNT_CAP = 4

    private enum HeaderBound {
        FIELD_NAME, FIELD_VALUE, COUNT

        List<Header> fields(int excess) {
            switch (this) {
                case FIELD_NAME -> [HttpFrozenHeadersIntegrationSpec.field('X-' + ('N' * (FIELD_CAP + excess - 2)), 'v')]
                case FIELD_VALUE -> [HttpFrozenHeadersIntegrationSpec.field('X-Wire', 'v' * (FIELD_CAP + excess))]
                case COUNT -> (1..<(COUNT_CAP + excess + 1)).collect {
                    HttpFrozenHeadersIntegrationSpec.field("X-Wire-${it}".toString(), 'v')
                }
            }
        }
    }

    private enum RefusedSequence {
        LOSSY_VALUE, INTERLEAVED_REPEAT

        List<Header> fields() {
            switch (this) {
                case LOSSY_VALUE -> [HttpFrozenHeadersIntegrationSpec.field('X-Mixed', 'leading\u000bcontrol')]
                case INTERLEAVED_REPEAT -> [
                    HttpFrozenHeadersIntegrationSpec.field('X-Mixed', 'first'),
                    HttpFrozenHeadersIntegrationSpec.field('X-Order', 'middle'),
                    HttpFrozenHeadersIntegrationSpec.field('x-mixed', 'last')
                ]
            }
        }

        String message() {
            switch (this) {
                case LOSSY_VALUE -> 'Invalid header value'
                case INTERLEAVED_REPEAT -> 'Repeated header is interleaved'
            }
        }
    }

    def "the real sender enforces its own frozen header #bound bound at cap plus #excess"() {
        given:
        def data = new HttpTransportTestData(transportBounds().headerFieldBytes(FIELD_CAP).items(COUNT_CAP).build())
        def fields = bound.fields(excess)
        def request = FrozenRequest.builder(PROFILE).method(POST).path('/bounded').headers(fields)
            .body(Bytes.copyOf([1] as byte[])).build()
        def executions = new AtomicInteger()
        def original = data.original(request: request, preExecute: { executions.incrementAndGet(); ALLOW })
        def sender = data.open()
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            if (excess == 0) {
                result instanceof TransportExchange.Received
                result.executeEntered()
                executions.get() == 1
                data.peer.requests.size() == 1
                def lines = callerFields(data)
                lines.size() == fields.size()
                lines == fields.collect { "${it.name()}: ${it.value()}".toString() }
                data.peer.requests.first().body().length == 1
            } else {
                result instanceof TransportExchange.StoppedBeforeHandoff
                result.reason() == HandoffStopReason.ADMISSION
                !result.executeEntered()
                executions.get() == 0
                data.peer.requests.isEmpty()
                data.peer.bytesSeen.get() == 0
            }
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        [bound, excess] << [HeaderBound.values().toList(), [0, 1]].combinations()
    }

    def "the pinned writer keeps raw header spelling whitespace and sequence alongside its own framing fields"() {
        given:
        def data = new HttpTransportTestData()
        def fields = [field('X-Mixed', 'one  two'), field('x-mIXed', 'three\tfour'), field('X-Order', 'last')]
        def original = data.original(request: data.request('/raw', fields, '{}', POST))
        def sender = data.open()
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            data.peer.requests.size() == 1
            def lines = callerFields(data)
            lines.size() == 3
            lines == ['X-Mixed: one  two', 'x-mIXed: three\tfour', 'X-Order: last']
            def wire = data.peer.requests.first()
            wire.values('Host') == [data.peer.origin().rawAuthority]
            wire.values('Content-Length') == ['2']
            wire.body().length == 2
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a #sequence header sequence is refused before an original can freeze or write"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def executions = new AtomicInteger()

        when:
        def original = data.original(request: data.request('/refused', sequence.fields()), preExecute: {
            executions.incrementAndGet()
            ALLOW
        })
        data.send(sender, original)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == sequence.message()
            data.peer.requests.isEmpty()
            data.peer.bytesSeen.get() == 0
            executions.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        sequence << RefusedSequence.values()
    }

    private static Header field(String name, String value) {
        Header.builder().name(name).value(value).build()
    }

    private static List<String> callerFields(HttpTransportTestData data) {
        data.peer.requests.first().fields().findAll { it.startsWith('X-') || it.startsWith('x-') }
    }
}
