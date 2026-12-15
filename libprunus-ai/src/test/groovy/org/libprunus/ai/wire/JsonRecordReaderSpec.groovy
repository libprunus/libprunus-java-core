package org.libprunus.ai.wire

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.wire.JsonRecordReader.Problem.*
import static org.libprunus.ai.wire.fixture.WireTestData.*
import static org.libprunus.json.JsonToken.*

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonLimits
import org.libprunus.json.JsonStringSpan
import spock.lang.Specification

class JsonRecordReaderSpec extends Specification {

    def "strict acceptance preserves the exact number lexeme #lexeme"() {
        given:
        def input = bytes(lexeme)

        when:
        def result = reader(input.size(), 0).read(input) { cursor ->
            cursor.next()
            cursor.text()
        }

        then:
        result == new JsonRecordReader.Result.Accepted(lexeme)

        where:
        lexeme << ['1.00e-2', '-0.00e+02', '9007199254740993', '5E+10']
    }

    def "record reader accepts a zero JSON depth without a refusal event"() {
        given:
        def log = new RefusalLogCapture(JsonRecordReader.packageName)
        def input = bytes('"' + PROBE + '"')

        when:
        def result = reader(input.size(), 0).read(input) { cursor ->
            cursor.next()
            cursor.text()
        }

        then:
        result == new JsonRecordReader.Result.Accepted(PROBE)
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "the record reader uses the default JSON depth when it is omitted"() {
        given:
        def input = bytes('[' * depth + '1' + ']' * depth)
        def limits = ReceptionLimits.builder().recordBytes(input.size()).build()
        def reader = new JsonRecordReader(limits)

        when:
        def result = reader.read(input) { cursor ->
            cursor.next()
            cursor.token()
        }

        then:
        result == expected

        where:
        depth || expected
        1_000 || new JsonRecordReader.Result.Accepted(START_ARRAY)
        1_001 || new JsonRecordReader.Result.Rejected(RECEIVE_LIMIT)
    }

    def "reception limits refuse #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)
        def builder = ReceptionLimits.builder().recordBytes(recordBytes).jsonDepth(jsonDepth)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Reception size or shape limit is out of range'
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario                     | recordBytes            | jsonDepth || rule              | subject
        'negative JSON depth'        | 64                     | -1        || RefusalRule.RANGE | 'json depth'
        'zero record bytes'          | 0                      | 0         || RefusalRule.RANGE | 'record bytes'
        'record bytes above ceiling' | Bytes.MAXIMUM_SIZE + 1 | 0         || RefusalRule.RANGE | 'record bytes'
    }

    def "reception limit builder refuses reuse"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)
        def builder = spentReceptionBuilderAndReader(64).first()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
        log.assertRefusal(RefusalRule.BUILDER_LIFECYCLE.label(), 'reception limits')

        cleanup:
        log?.close()
    }

    def "the first reader still accepts text after its limits builder refuses reuse"() {
        given:
        def input = bytes('"' + PROBE + '"')
        def (builder, reader) = spentReceptionBuilderAndReader(input.size())
        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'

        when:
        def accepted = reader.read(input) { cursor ->
            cursor.next()
            cursor.text()
        }

        then:
        accepted == new JsonRecordReader.Result.Accepted(PROBE)
    }

    def "the reader honors a record byte budget larger than the default JSON text budget"() {
        given:
        int characters = JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS + 1
        def input = bytes('"' + 'g' * characters + '"')
        def limits = ReceptionLimits.builder().recordBytes(input.size()).jsonDepth(0).build()

        when:
        def result = new JsonRecordReader(limits).read(input) { cursor ->
            cursor.next()
            cursor.text().length()
        }

        then:
        result == new JsonRecordReader.Result.Accepted(characters)
    }

    def "unknown nested values count even after the desired fact has been staged"() {
        given:
        def input = bytes('{"value":-0.00e+02,"unknown":[[1]]}')

        when:
        def result = reader(64, depth).read(input) { cursor ->
            cursor.next()
            cursor.next()
            cursor.next()
            cursor.text()
        }

        then:
        result == expected

        where:
        depth || expected
        3     || new JsonRecordReader.Result.Accepted('-0.00e+02')
        2     || new JsonRecordReader.Result.Rejected(RECEIVE_LIMIT)
    }

    def "distinguishes acceptance from a depth refusal and malformed JSON after staging"() {
        given:
        def input = bytes('["safe",[[0]]' + ending)
        def staged = []

        when:
        def result = reader(64, depth).read(input) { cursor ->
            cursor.next()
            cursor.next()
            staged << cursor.text()
            cursor.text()
        }

        then:
        verifyAll {
            staged == ['safe']
            result == expected
        }

        where:
        ending | depth || expected
        ']'    | 3     || new JsonRecordReader.Result.Accepted('safe')
        ']'    | 2     || new JsonRecordReader.Result.Rejected(RECEIVE_LIMIT)
        ',]'   | 3     || new JsonRecordReader.Result.Rejected(RESPONSE_INVALID)
    }

    def "record reader logs one redacted #rule refusal and preserves its typed result"() {
        given:
        def input = bytes('["' + PROBE + '",[[0]]' + ending)
        def reader = reader(64, depth)
        def log = new RefusalLogCapture(JsonRecordReader.packageName)

        when:
        def result = reader.read(input) { cursor ->
            cursor.next()
            cursor.next()
            cursor.text()
        }

        then:
        result == new JsonRecordReader.Result.Rejected(problem)
        log.assertRefusal(rule, 'json record')

        cleanup:
        log?.close()

        where:
        ending | depth || problem          | rule
        ']'    | 2     || RECEIVE_LIMIT    | RefusalRule.LIMIT_EXCEEDED.label()
        ',]'   | 3     || RESPONSE_INVALID | RefusalRule.FORMAT.label()
    }

    def "strict rejection of #problem discards the staged projection"() {
        given:
        def staged = []
        def input = bytes('["safe",' + tail)
        def log = new RefusalLogCapture(JsonRecordReader.packageName)

        when:
        def result = reader(64, 4).read(input) { cursor ->
            cursor.next()
            cursor.next()
            staged << cursor.text()
            cursor.text()
        }

        then:
        verifyAll {
            staged == ['safe']
            result == new JsonRecordReader.Result.Rejected(RESPONSE_INVALID)
            log.assertRefusal(RefusalRule.FORMAT.label(), 'json record')
        }

        cleanup:
        log?.close()

        where:
        problem                    | tail
        'duplicate member'         | '{"x":1,"x":2}]'
        'lone escaped surrogate'   | '"\\uD800"]'
        'trailing value'           | '0] []'
        'invalid syntax'           | '0,]'
        'noncharacter'             | '"' + String.valueOf((char) 0xFFFF) + '"]'
    }

    def "strict decoding rejects malformed UTF-8 and a JSON BOM"() {
        given:

        when:
        def result = reader(32, 2).read(input) { 'staged only' }

        then:
        result == new JsonRecordReader.Result.Rejected(RESPONSE_INVALID)

        where:
        input << [Bytes.copyOf([34, -19, -96, -128, 34] as byte[]), bytes('\uFEFF{}')]
    }

    def "invalid provider facts are distinct from malformed JSON after the same field is staged"() {
        given:
        def tokenSeen = []
        def log = new RefusalLogCapture(JsonRecordReader.packageName)

        when:
        def result = reader(32, 2).read(bytes(input)) { cursor ->
            cursor.next()
            cursor.next()
            cursor.next()
            tokenSeen << cursor.token()
            if (cursor.token() != STRING) {
                throw new JsonRecordReader.ProjectionFailure()
            }
            cursor.text()
        }

        then:
        result == new JsonRecordReader.Result.Rejected(problem)
        tokenSeen == [NUMBER]
        log.assertRefusal(rule.label(), 'json record')

        cleanup:
        log?.close()

        where:
        input              || problem            | rule
        '{"title":17}'     || PROJECTION_INVALID | RefusalRule.CONSTRAINT
        '{"title":17} []'  || RESPONSE_INVALID   | RefusalRule.FORMAT
    }

    def "accepted projection retains the string span across cursor advance and maps UTF-8 and escape boundaries"() {
        given:
        def input = bytes('["aé\\u0062",0]')
        def tokenAfterAdvance = []
        def nonStringSpans = []

        when:
        def result = reader(32, 1).read(input) { cursor ->
            cursor.next()
            cursor.next()
            JsonStringSpan span = cursor.stringSpan()
            cursor.next()
            tokenAfterAdvance << cursor.token()
            nonStringSpans << cursor.stringSpan()
            span
        }

        then:
        result instanceof JsonRecordReader.Result.Accepted
        tokenAfterAdvance == [NUMBER]
        nonStringSpans == [null]
        verifyAll(result.value()) {
            sourceStart() == 1L
            sourceEnd() == 12L
            (2L..11L).collect { offset -> decodedCodePointAt(offset) } ==
                    [OptionalLong.of(0), OptionalLong.of(1), OptionalLong.empty(), OptionalLong.of(2)] +
                    Collections.nCopies(5, OptionalLong.empty()) + [OptionalLong.of(3)]
        }
    }

    def "a string span staged before a malformed suffix never becomes an accepted projection"() {
        given:
        def staged = []

        when:
        def result = reader(32, 2).read(bytes('["aé",]')) { cursor ->
            cursor.next()
            cursor.next()
            def span = cursor.stringSpan()
            staged << span
            span
        }

        then:
        staged.size() == 1
        staged.first() instanceof JsonStringSpan
        result == new JsonRecordReader.Result.Rejected(RESPONSE_INVALID)
    }

    def "a failed projection propagates its original program error"() {
        given:
        def fault = new IllegalStateException('projection failed')

        when:
        reader(32, 1).read(bytes('0')) { throw fault }

        then:
        def failure = thrown(IllegalStateException)
        failure.is(fault)
    }

    def "accepts a multibyte record at the public byte limit and invokes the field callback once"() {
        given:
        def input = bytes('"é"')
        def reader = JsonRecordReader.open(ReceptionLimits.builder().recordBytes(input.size()).build())
        def observed = []

        when:
        def result = reader.read(input) { cursor ->
            cursor.next()
            observed.add(cursor.text())
            observed.first()
        }

        then:
        result == new JsonRecordReader.Result.Accepted('é')
        observed == ['é']
    }

    def "refuses a record one byte beyond the public byte limit before decoding"() {
        given:
        def reader = JsonRecordReader.open(ReceptionLimits.builder().recordBytes(bytes('"é"').size()).build())
        def input = bytes('"éa"')
        def log = new RefusalLogCapture(JsonRecordReader.packageName)

        when:
        def result = reader.read(input) { throw new AssertionError('Field callback ran after byte refusal') }

        then:
        result == new JsonRecordReader.Result.Rejected(RECEIVE_LIMIT)
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'json record')

        cleanup:
        log?.close()
    }

    private static JsonRecordReader reader(int recordBytes, int jsonDepth) {
        new JsonRecordReader(ReceptionLimits.builder().recordBytes(recordBytes).jsonDepth(jsonDepth).build())
    }

    private static List<?> spentReceptionBuilderAndReader(int recordBytes) {
        def builder = ReceptionLimits.builder().recordBytes(recordBytes).jsonDepth(0)
        [builder, new JsonRecordReader(builder.build())]
    }
}
