package org.libprunus.ai.wire

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE_NUMBER
import static org.libprunus.ai.wire.ReceiveBoundary.Format.*
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT
import static org.libprunus.ai.wire.ReceiveBoundary.State.*
import static org.libprunus.ai.wire.fixture.WireTestData.*

import java.nio.ByteBuffer
import java.util.function.Consumer
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonToken
import spock.lang.Specification

class ReceiveBoundarySpec extends Specification {

    def "receive limits refuse #field with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        limits(wire, decoded, records, recordBytes)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Reception size or shape limit is out of range'
        log.assertRefusal(RefusalRule.RANGE.label(), field, PROBE_NUMBER.toString())

        cleanup:
        log?.close()

        where:
        wire          | decoded       | records | recordBytes || field
        -PROBE_NUMBER | 64            | 1       | 16          || 'wire bytes'
        64            | -PROBE_NUMBER | 1       | 16          || 'decoded bytes'
        64            | 64            | 0       | 16          || 'record count'
        64            | 64            | 1       | 0           || 'record bytes'
        64            | 64            | 1       | 33_554_433  || 'record bytes'
    }

    def "receive limits retain the configured budgets at the record byte ceiling"() {
        given:
        def builder = recordCeilingBuilder()

        when:
        def limits = builder.build()

        then:
        [limits.wireBytes(), limits.decodedBytes(), limits.records(), limits.recordBytes()] ==
                [PROBE_NUMBER, 64, 1, 33_554_432]
    }

    def "receive limits refuse reuse of a builder spent at the record byte ceiling"() {
        given:
        def builder = spentBuilder(recordCeilingBuilder())
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        verifyAll {
            refusal.message == 'The builder has already been used'
            log.assertRefusal(RefusalRule.BUILDER_LIFECYCLE.label(), 'reception limits', PROBE_NUMBER.toString())
        }

        cleanup:
        log?.close()
    }

    def "projects at the exact record byte budget and refuses the next byte before projection"() {
        given:
        def log = new RefusalLogCapture(ReceiveBoundary.packageName)
        def input = '"' + PROBE + 'é"'
        int size = PROBE.length() + 4
        def reader = new JsonRecordReader(ReceptionLimits.builder().recordBytes(size - excess).jsonDepth(0).build())
        def staged = []
        def results = []
        def boundary = ReceiveBoundary.open(JSON, limits(size, size, 1, size - excess), { record ->
            results << reader.read(record.data()) { cursor ->
                cursor.next()
                staged << cursor.token()
                cursor.text()
            }
            ACCEPT
        })

        when:
        boundary.acceptWire(buffer(input), boundary::acceptDecoded)
        boundary.finish()

        then:
        boundary.state() == state
        results == expected
        staged == expectedStaging
        log.events.collect { it.argumentArray.toList() } == refusals

        cleanup:
        log?.close()

        where:
        excess || state         | expected                                                  | expectedStaging    | refusals
        0      || ENDED         | [new JsonRecordReader.Result.Accepted(PROBE + 'é')]        | [JsonToken.STRING] | []
        1      || RECEIVE_LIMIT | []                                                        | []                 | [[RefusalRule.LIMIT_EXCEEDED.label(), 'record bytes']]
    }

    def "the #ledger ledger preserves complete records at #bound with the same limiting byte around split #split"() {
        given:
        def probes = new RecordProbe()
        def wireSeen = new StringBuilder()
        def decodedSeen = new StringBuilder()
        def expansion = ['A': '0\n', 'B': '1\n', 'C': '2', 'D': '\n']

        when:
        def boundary = ReceiveBoundary.open(JSONL, limits(wireCap, decodedCap, 4, 6), probes::record)
        Consumer<ByteBuffer> decode = { wire ->
            byte[] data = new byte[wire.remaining()]
            wire.get(data)
            def acceptedWire = new String(data, UTF_8)
            wireSeen.append(acceptedWire)
            def decoded = buffer(acceptedWire.collect { expansion[it] }.join())
            def original = decoded.asReadOnlyBuffer()
            boundary.acceptDecoded(decoded)
            if (decoded.position() > 0) {
                original.limit(decoded.position())
                decodedSeen.append(UTF_8.decode(original))
            }
        }
        feed(boundary, 'ABCD', split, decode)
        boundary.finish()

        then:
        verifyAll {
            wireSeen.toString() == expectedWire
            decodedSeen.toString() == expectedDecoded
            boundary.state() == state
            probes.frames == records
            probes.projected == records.size()
            probes.published == records
            probes.refusals.isEmpty()
        }

        where:
        [[ledger, bound, wireCap, decodedCap, expectedWire, expectedDecoded, state, records], split] << [
            [
                ['wire', 'exact', 4L, 6L, 'ABCD', '0\n1\n2\n', ENDED, ['0', '1', '2']],
                ['decoded', 'exact', 4L, 6L, 'ABCD', '0\n1\n2\n', ENDED, ['0', '1', '2']],
                ['wire', 'first excess', 3L, 6L, 'ABC', '0\n1\n2', RECEIVE_LIMIT, ['0', '1']],
                ['decoded', 'first excess', 4L, 5L, 'ABCD', '0\n1\n2', RECEIVE_LIMIT, ['0', '1']]
            ], [0, 3, 4]
        ].combinations()
    }

    def "ordinary JSON enters projection on clean EOF and skips it when the byte cap is exceeded"() {
        given:
        def probes = new RecordProbe()
        def media = '{"answer":1.00e-2}'
        def cap = bytes(media).size()

        when:
        def boundary = ReceiveBoundary.open(JSON, limits(cap, 80, 1, cap), probes::record)
        feed(boundary, payload, cap, boundary::acceptDecoded)
        def framesBeforeFinish = probes.frames.toList()
        boundary.finish()

        then:
        verifyAll {
            framesBeforeFinish.isEmpty()
            boundary.state() == state
            probes.frames == frames
            probes.projected == projected
            probes.published == published
            probes.refusals.isEmpty()
        }

        where:
        payload             || state         | frames                  | projected | published
        '{"answer":1.00e-2}'  || ENDED         | ['{"answer":1.00e-2}'] | 1         | ['1.00e-2']
        '{"answer":1.00e-2} ' || RECEIVE_LIMIT | []                     | 0         | []
    }

    def "a valid-looking ordinary envelope followed by transport disconnect is never promoted without clean EOF"() {
        given:
        def frames = []

        when:
        def boundary = ReceiveBoundary.open(JSON, limits(64, 64, 1, 32), { frames << text(it.data()); ACCEPT })
        boundary.acceptDecoded(buffer('{"terminal":true}'))

        then:
        boundary.state() == OPEN
        frames.isEmpty()
    }

    def "SSE accepts CR LF and CRLF across splits and never promotes undelimited data at EOF"() {
        given:
        def probes = new RecordProbe()
        def stream = ': pulse\r\n\r\ndata: -0.00e+02\r\rdata: 2\ndata: \n\ndata: 3\n'

        when:
        def boundary = ReceiveBoundary.open(SSE, limits(128, 128, 4, 10), probes::record)
        feed(boundary, stream, split, boundary::acceptDecoded)
        boundary.finish()

        then:
        verifyAll {
            boundary.state() == ENDED
            probes.frames == ['-0.00e+02', '2\n']
            probes.projected == 2
            probes.published == ['-0.00e+02', '2']
            probes.refusals.isEmpty()
        }

        where:
        split << [0, 8, 10, 11, 27, 31, 46]
    }

    def "SSE counts comments empty units and duplicates before the first #ledger excess"() {
        given:
        def probes = new RecordProbe()
        def stream = ': keepalive\n: still alive\n\n\ndata: 7\n\ndata: 7\n\ndata: 8\n\n'

        when:
        def boundary = ReceiveBoundary.open(SSE, limits(128, 128, count, 1), probes::record)
        feed(boundary, stream, 24, boundary::acceptDecoded)
        boundary.finish()

        then:
        verifyAll {
            boundary.state() == state
            probes.frames == facts
            probes.projected == facts.size()
            probes.published == facts
            probes.refusals.isEmpty()
        }

        where:
        ledger  | count || state         | facts
        'count' | 4     || RECEIVE_LIMIT | ['7', '7']
        'none'  | 5     || ENDED         | ['7', '7', '8']
    }

    def "SSE charges each joined LF against the record bound before publication"() {
        given:
        def probes = new RecordProbe()

        when:
        def boundary = ReceiveBoundary.open(SSE, limits(64, 64, 2, maximum), probes::record)
        feed(boundary, 'data: 1\n\ndata: 2\ndata: \n\n', split, boundary::acceptDecoded)
        boundary.finish()

        then:
        verifyAll {
            boundary.state() == state
            probes.frames == frames
            probes.published == published
            probes.projected == probes.frames.size()
            probes.refusals.isEmpty()
        }

        where:
        [[maximum, state, frames, published], split] << [
            [[1, RECEIVE_LIMIT, ['1'], ['1']], [2, ENDED, ['1', '2\n'], ['1', '2']]],
            [0, 21, 22]
        ].combinations()
    }

    def "SSE charges the event name and the joined data together against the record bound with no partial record"() {
        given:
        def delivered = []

        when:
        def boundary = ReceiveBoundary.open(SSE, limits(256, 256, 2, maximum), { record ->
            delivered << [text(record.data()), record.eventName().orElse(null)]
            ACCEPT
        })
        feed(boundary, stream, split, boundary::acceptDecoded)
        boundary.finish()

        then:
        verifyAll {
            boundary.state() == state
            delivered == expected
        }

        where:
        [[stream, maximum, state, expected], split] << [
            [
                ['event: ab\ndata: cd\n\n', 4, ENDED, [['cd', 'ab']]],
                ['event: ab\ndata: cd\n\n', 3, RECEIVE_LIMIT, []],
                ['event: ab\ndata: c\ndata: d\n\n', 5, ENDED, [['c\nd', 'ab']]],
                ['event: ab\ndata: c\ndata: d\n\n', 4, RECEIVE_LIMIT, []],
                ['event: abcd\nevent: x\ndata: yz\n\n', 4, ENDED, [['yz', 'x']]],
                ['event: abcd\ndata: yz\n\n', 4, RECEIVE_LIMIT, []],
                ['id: 123456789\nretry: 99\n: note\ndata: ab\n\n', 2, ENDED, [['ab', null]]],
                ['data: é\n\n', 2, ENDED, [['é', null]]],
                ['data: é\n\n', 1, RECEIVE_LIMIT, []],
            ],
            [1, 3, 7, 8]
        ].combinations()
    }

    def "SSE debits the leading stream BOM but strict JSON rejects a BOM inside a data payload"() {
        given:
        def probes = new RecordProbe()
        def stream = '\uFEFFdata: 1\n\ndata: \uFEFF2\n\n'
        int size = bytes(stream).size()

        when:
        def boundary = ReceiveBoundary.open(SSE,
                limits(size - wireExcess, size - decodedExcess, 2, 8), probes::record)
        feed(boundary, stream, split, boundary::acceptDecoded)
        boundary.finish()

        then:
        verifyAll {
            boundary.state() == state
            probes.frames == frames
            probes.published == ['1']
            probes.refusals == refusals
        }

        where:
        [[wireExcess, decodedExcess, state, frames, refusals], split] << [
            [
                [0, 0, ENDED, ['1', '\uFEFF2'], [JsonRecordReader.Problem.RESPONSE_INVALID]],
                [1, 0, RECEIVE_LIMIT, ['1'], []],
                [0, 1, RECEIVE_LIMIT, ['1'], []]
            ], [0, 1, 2, 3]
        ].combinations()
    }

    def "JSONL strips split CRLF counts an empty line and clears retained final bytes at clean EOF"() {
        given:
        def probes = new RecordProbe()
        when:
        def boundary = ReceiveBoundary.open(JSONL, limits(32, 32, count, tail.length()), probes::record)
        feed(boundary, '1\r\n\n' + tail, 2, boundary::acceptDecoded)
        def beforeFinish = probes.frames.toList()
        def retainedBeforeFinish = boundary.retainedDecodedBytes()
        boundary.finish()
        then:
        verifyAll {
            beforeFinish == ['1', '']
            retainedBeforeFinish == (state == ENDED ? tail.length() : 0)
            boundary.state() == state
            boundary.retainedDecodedBytes() == 0
            probes.frames == frames
            probes.published == facts
            probes.refusals == [JsonRecordReader.Problem.RESPONSE_INVALID]
        }
        where:
        count | tail  || state         | frames            | facts
        2     | '2'   || RECEIVE_LIMIT | ['1', '']         | ['1']
        3     | '2'   || ENDED         | ['1', '', '2']    | ['1', '2']
        3     | '2\r' || ENDED        | ['1', '', '2\r'] | ['1', '2']
    }
    def "receive refuses #scenario with one sanitized DEBUG event for #format"() {
        given:
        def log = new RefusalLogCapture(ReceiveBoundary.packageName)
        def received = []
        def boundary = ReceiveBoundary.open(format, limits(wireCap, decodedCap, count, recordCap), { received << text(it.data()); ACCEPT })

        when:
        boundary.acceptWire(buffer(input), boundary::acceptDecoded)
        boundary.finish()
        boundary.acceptWire(buffer(PROBE), boundary::acceptDecoded)

        then:
        boundary.state() == RECEIVE_LIMIT
        received == records
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario                     | format | wireCap | decodedCap | count | recordCap       | input                                 || records  | subject
        'wire byte overflow'         | JSON   | 2L      | 256L       | 3     | 64              | PROBE                                || []       | 'wire bytes'
        'decoded byte overflow'      | JSON   | 256L    | 2L         | 3     | 64              | PROBE                                || []       | 'decoded bytes'
        'decoded and wire overflow'  | JSON   | 3L      | 2L         | 3     | 64              | PROBE                                || []       | 'decoded bytes'
        'record byte overflow'       | JSON   | 256L    | 256L       | 3     | 2               | PROBE                                || []       | 'record bytes'
        'record count while reading' | JSONL  | 256L    | 256L       | 1     | 64              | '1\n' + PROBE + '\n'                 || ['1']    | 'record count'
        'record count at EOF'        | JSONL  | 256L    | 256L       | 1     | 64              | PROBE + '\n\r'                       || [PROBE] | 'record count'
        'SSE record count'           | SSE    | 256L    | 256L       | 1     | 64              | 'data: 1\n\ndata: ' + PROBE + '\n\n' || ['1']    | 'record count'
        'SSE payload overflow'       | SSE    | 256L    | 256L       | 3     | 2               | 'data: ' + PROBE + '\n\n'            || []       | 'SSE framing'
        'SSE joined LF at colon'     | SSE    | 256L    | 256L       | 3     | PROBE.length() | 'data: ' + PROBE + '\ndata:\n\n'     || []       | 'SSE framing'
        'SSE joined LF at line end'  | SSE    | 256L    | 256L       | 3     | PROBE.length() | 'data: ' + PROBE + '\ndata\n\n'      || []       | 'SSE framing'
    }

    def "receive accepts a complete #format record without a refusal event"() {
        given:
        def log = new RefusalLogCapture(ReceiveBoundary.packageName)
        def received = []
        int inputBytes = input.getBytes(UTF_8).length
        int recordBytes = record.getBytes(UTF_8).length
        def boundary = ReceiveBoundary.open(format, limits(inputBytes, inputBytes, 1, recordBytes), { received << text(it.data()); ACCEPT })

        when:
        boundary.acceptWire(buffer(input), boundary::acceptDecoded)
        boundary.finish()

        then:
        boundary.state() == ENDED
        received == [record]
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        format | input                        || record
        JSON   | '"' + PROBE + '"'           || '"' + PROBE + '"'
        JSONL  | '"' + PROBE + '"\n'         || '"' + PROBE + '"'
        SSE    | 'data: "' + PROBE + '"\n\n' || '"' + PROBE + '"'
    }

    def "SSE event names survive split input and reset at each block"() {
        given:
        def payload = 'event: old\r\nevent: selected\r\ndata: 1\r\n\r\n' +
            'event: discarded\n\n: comment\ndata: 2\n\nevent: empty\nevent:\ndata: 3\n\n'
        def deliveries = []
        def boundary = ReceiveBoundary.open(SSE, limits(256, 256, 4, 32), { record ->
            deliveries << [record.eventName(), text(record.data())]
            ACCEPT
        })

        when:
        feed(boundary, payload, split, boundary::acceptDecoded)
        boundary.finish()

        then:
        verifyAll {
            boundary.state() == ENDED
            deliveries == [[Optional.of('selected'), '1'], [Optional.empty(), '2'], [Optional.empty(), '3']]
        }

        where:
        split << [0, 2, 11, 12, 24, 25, 27]
    }

    def "SSE replaces a malformed split event name without dispatching it as the recognized event"() {
        given:
        def recognized = Optional.of('finished')
        def names = []
        def dispatched = []
        byte[] prefix = 'event: finish'.getBytes(UTF_8)
        byte[] suffix = 'ed\ndata: 0\n\nevent: finished\ndata: 1\n\n'.getBytes(UTF_8)
        def first = ByteBuffer.allocate(prefix.length + 1).put(prefix).put((byte) 0xE2).flip()
        def second = ByteBuffer.allocate(suffix.length + 1).put((byte) 0x82).put(suffix).flip()
        def boundary = ReceiveBoundary.open(SSE, limits(128, 128, 2, 32), { record ->
            names << record.eventName()
            if (record.eventName() == recognized) {
                dispatched << text(record.data())
            }
            ACCEPT
        })

        when:
        boundary.acceptWire(first, boundary::acceptDecoded)
        boundary.acceptWire(second, boundary::acceptDecoded)
        boundary.finish()

        then:
        boundary.state() == ENDED
        names == [Optional.of('finish�ed'), recognized]
        dispatched == ['1']
    }

    def "a JSONL record with a staged field commits only after strict validation"() {
        given:
        def probes = new RecordProbe()
        def boundary = ReceiveBoundary.open(JSONL, limits(128, 128, 2, 32), probes::record)

        when:
        boundary.acceptWire(buffer('{"amount":17,}\n{"amount":23}\n'), boundary::acceptDecoded)
        boundary.finish()

        then:
        boundary.state() == ENDED
        probes.projected == 2
        probes.refusals == [JsonRecordReader.Problem.RESPONSE_INVALID]
        probes.published == ['23']
    }

    private static ReceptionLimits.Builder recordCeilingBuilder() {
        ReceptionLimits.builder().wireBytes(PROBE_NUMBER).decodedBytes(64).records(1).recordBytes(33_554_432)
    }

    private static ReceptionLimits limits(long wire, long decoded, int records, int recordBytes) {
        ReceptionLimits.builder().wireBytes(wire).decodedBytes(decoded).records(records).recordBytes(recordBytes).build()
    }

    private static void feed(ReceiveBoundary boundary, String stream, int split, Consumer<ByteBuffer> decode) {
        byte[] input = stream.getBytes(UTF_8)
        boundary.acceptWire(ByteBuffer.wrap(input, 0, split), decode)
        boundary.acceptWire(ByteBuffer.wrap(input, split, input.length - split), decode)
    }

    private static final class RecordProbe {
        final List<String> frames = []
        final List<String> published = []
        final List<JsonRecordReader.Problem> refusals = []
        int projected

        ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord received) {
            Bytes record = received.data()
            frames << text(record)
            def reader = new JsonRecordReader(ReceptionLimits.builder().recordBytes(64).jsonDepth(4).build())
            def parsed = reader.read(record) { cursor ->
                projected++
                while (cursor.next()) {
                    if (cursor.token() == JsonToken.NUMBER) {
                        return cursor.text()
                    }
                }
                null
            }
            if (parsed instanceof JsonRecordReader.Result.Accepted) {
                published << parsed.value()
            } else {
                refusals << parsed.problem()
            }
            ACCEPT
        }
    }
}
