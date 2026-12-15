package org.libprunus.ai.wire

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.wire.ReceiveBoundary.Format.*
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.*
import static org.libprunus.ai.wire.ReceiveBoundary.State.*
import static org.libprunus.ai.wire.fixture.WireTestData.buffer
import static org.libprunus.ai.wire.fixture.WireTestData.text

import org.libprunus.ai.catalog.ReceptionLimits
import spock.lang.Specification

class ReceiveCapacityIntegrationSpec extends Specification {
    private static final int BUDGET = 256
    private static final String NAMED = 'event:rank\r\ndata: 1\r\ndata:2\r\n\r\n'

    def 'identity reception charges only bytes consumed before the buffer pauses and resumes the same record'() {
        given:
        def records = []
        def boundary = open(format, BUDGET, BUDGET) { arrival ->
            records.add([arrival.eventName(), text(arrival.data())])
            ACCEPT
        }
        def input = buffer(source)

        when:
        boundary.acceptIdentity(input, ceiling)
        def paused = [input.position(), boundary.wireBytesAdmitted(), boundary.decodedBytesAdmitted(), boundary.retainedDecodedBytes(),
            boundary.identityReadAllowance(BUDGET), boundary.state(), records.toList()]
        boundary.acceptIdentity(buffer(''), ceiling)
        boundary.finish()
        def beforeResumption = boundary.state()
        boundary.acceptIdentity(input, BUDGET)
        boundary.finish()

        then:
        verifyAll {
            paused == [prefix, prefix, prefix, ceiling, 0, OPEN, []]
            beforeResumption == OPEN
            records == [[event, expected]]
            boundary.wireBytesAdmitted() == source.length()
            boundary.decodedBytesAdmitted() == source.length()
            boundary.recordsAdmitted() == 1
            boundary.retainedDecodedBytes() == 0
            boundary.state() == ENDED
        }

        where:
        format | source     | ceiling || prefix                      | event               | expected
        JSON   | '123'      | 1       || 1                           | Optional.empty()    | '123'
        JSONL  | '123\n'    | 1       || 1                           | Optional.empty()    | '123'
        SSE    | NAMED      | 0       || 'event:'.length()           | Optional.of('rank') | '1\n2'
        SSE    | NAMED      | 4       || 'event:rank\r\ndata: '.length() || Optional.of('rank') | '1\n2'
        SSE    | NAMED      | 5       || 'event:rank\r\ndata: 1\r\ndata'.length() | Optional.of('rank') | '1\n2'
        SSE    | NAMED      | 6       || 'event:rank\r\ndata: 1\r\ndata:'.length() | Optional.of('rank') | '1\n2'
    }

    def 'a saturated SSE buffer still consumes allowed framing and drops unknown or event-only fields'() {
        given:
        def records = []
        def boundary = open(SSE, BUDGET, BUDGET) { arrival ->
            records.add([arrival.eventName(), text(arrival.data())])
            ACCEPT
        }

        when:
        boundary.acceptIdentity(buffer(source), ceiling)
        boundary.finish()

        then:
        verifyAll {
            boundary.state() == ENDED
            boundary.decodedBytesAdmitted() == source.getBytes(UTF_8).length
            boundary.recordsAdmitted() == count
            boundary.retainedDecodedBytes() == 0
            records == frames
        }

        where:
        source                                                                          | ceiling || count | frames
        'event:\r\ndata:\r\n\r\n'                                                        | 0       || 1     | [[Optional.empty(), '']]
        'data\ndata\n\n'                                                                  | 1       || 1     | [[Optional.empty(), '\n']]
        'event: rank\r\nextra:value\r\ndata ignored\r\ndata:1\r\n\r\n'                  | 5       || 1     | [[Optional.of('rank'), '1']]
        'event: rank\n\ndata\n\n'                                                       | 4       || 2     | [[Optional.empty(), '']]
        'event: rank\n\ndata: 1\n\ndata: 2\n\n'                                      | 4       || 3     | [[Optional.empty(), '1'], [Optional.empty(), '2']]
    }

    def 'identity reception probes one limiting byte without dispatching a partial suffix'() {
        given:
        def records = []
        def boundary = open(JSONL, wire, decoded) { arrival -> records.add(text(arrival.data())); ACCEPT }
        def input = buffer('1\n23\n')
        def allowance = boundary.identityReadAllowance(BUDGET)

        when:
        boundary.acceptIdentity(input, BUDGET)
        boundary.finish()

        then:
        verifyAll {
            allowance == 4
            boundary.state() == RECEIVE_LIMIT
            records == ['1']
            boundary.wireBytesAdmitted() == 3
            boundary.decodedBytesAdmitted() == 3
            boundary.retainedDecodedBytes() == 0
            input.position() == 3
        }

        where:
        wire   | decoded
        3      | BUDGET
        BUDGET | 3
    }

    def 'stopping while waiting for body capacity discards the retained prefix permanently'() {
        given:
        def records = []
        def boundary = open(SSE, BUDGET, BUDGET) { arrival -> records.add(text(arrival.data())); ACCEPT }
        def input = buffer(NAMED)
        boundary.acceptIdentity(input, 5)
        def charged = input.position()

        when:
        boundary.stop()
        boundary.acceptIdentity(input, BUDGET)
        boundary.finish()

        then:
        verifyAll {
            boundary.state() == STOPPED
            boundary.retainedDecodedBytes() == 0
            boundary.wireBytesAdmitted() == charged
            boundary.decodedBytesAdmitted() == charged
            boundary.identityReadAllowance(BUDGET) == 0
            records.isEmpty()
        }
    }

    def 'a record callback that closes the projection keeps later data undispatched'() {
        given:
        def records = []
        def boundary = open(format, BUDGET, BUDGET) { arrival -> records.add(text(arrival.data())); STOP }

        when:
        boundary.acceptDecoded(buffer(source))
        boundary.finish()
        boundary.acceptDecoded(buffer(source))

        then:
        verifyAll {
            boundary.state() == STOPPED
            boundary.retainedDecodedBytes() == 0
            boundary.recordsAdmitted() == 1
            records == ['1']
        }

        where:
        format | source
        JSON   | '1'
        JSONL  | '1\n2\n'
        SSE    | 'data: 1\n\ndata: 2\n\n'
    }

    private static ReceiveBoundary open(ReceiveBoundary.Format format, long wire, long decoded, Closure receiver) {
        ReceiveBoundary.open(format, ReceptionLimits.builder().wireBytes(wire).decodedBytes(decoded)
            .records(4).recordBytes(32).build(), receiver)
    }
}
