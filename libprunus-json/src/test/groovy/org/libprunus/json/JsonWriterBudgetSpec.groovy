package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.array
import static org.libprunus.json.fixture.JsonWritingFixture.budgetRows
import static org.libprunus.json.fixture.JsonWritingFixture.codePoint
import static org.libprunus.json.fixture.JsonWritingFixture.codePointCount
import static org.libprunus.json.fixture.JsonWritingFixture.member
import static org.libprunus.json.fixture.JsonWritingFixture.number
import static org.libprunus.json.fixture.JsonWritingFixture.object
import static org.libprunus.json.fixture.JsonWritingFixture.startsWith
import static org.libprunus.json.fixture.JsonWritingFixture.text
import static org.libprunus.json.fixture.JsonWritingFixture.utf8
import static org.libprunus.json.fixture.JsonWritingFixture.writtenBytes

import spock.lang.Specification

class JsonWriterBudgetSpec extends Specification {

    static final String SWEEP_TEXT = '{"a":[1,"x\\ny' + new String(Character.toChars(0x1F600)) + '"],"b":{"c":true}}'

    def "a budget of exactly the written code points for #row.name writes the whole output to both sinks once"() {
        given:
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def digestSink = new RecordingUtf8Sink(journal, 'digest')
        def output = JsonOutput.withBytesAndDigestSink(bytesSink, digestSink)

        when:
        def result = JsonWriter.canonical(row.root, codePointCount(row.text), output)

        then:
        verifyAll {
            result instanceof JsonWriteResult.Written
            bytesSink.received() == utf8(row.text)
            digestSink.received() == bytesSink.received()
            bytesSink.slices*.toList() == digestSink.slices*.toList()
            bytesSink.sealCalls == 1
        }

        where:
        row << budgetRows()
    }

    def "a budget one code point short refuses #row.name and the refused fragment has zero bytes written to either sink"() {
        given:
        def refusedEnd = row.refusedEnd as int
        def budget = codePointCount(row.text.substring(0, refusedEnd)) - 1L
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def digestSink = new RecordingUtf8Sink(journal, 'digest')
        def output = JsonOutput.withBytesAndDigestSink(bytesSink, digestSink)

        when:
        def result = JsonWriter.canonical(row.root, budget, output)
        def received = bytesSink.received()
        def lowerLength = utf8(row.text.substring(0, row.lower as int)).length
        def upperLength = utf8(row.text.substring(0, row.upper as int)).length

        then:
        verifyAll {
            result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
            startsWith(utf8(row.text), received)
            received.length >= lowerLength
            received.length <= upperLength
            digestSink.received() == received
            bytesSink.sealCalls == 0
        }

        where:
        row << budgetRows()
    }

    def "every budget below the output length is refused with an accepted prefix and no reservation beyond it"() {
        given:
        def bytesSink = new RecordingByteSink([])
        def expectedBytes = utf8(SWEEP_TEXT)
        def root = object(
                member('a', array(number('1'), text('x' + codePoint(10) + 'y' + codePoint(0x1F600)))),
                member('b', object(member('c', JsonBoolean.TRUE))))

        when:
        def result = JsonWriter.canonical(root, budget, JsonOutput.withBytes(bytesSink))
        def received = bytesSink.received()

        then:
        verifyAll {
            result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
            startsWith(expectedBytes, received)
            received.length < expectedBytes.length
            codePointCount(new String(received, 'UTF-8')) <= budget
            bytesSink.sealCalls == 0
        }

        where:
        budget << (1L..<(codePointCount(SWEEP_TEXT) as long)).toList()
    }

    def "a budget equal to the output length accepts the sweep document"() {
        given:
        def bytesSink = new RecordingByteSink([])
        def root = object(
                member('a', array(number('1'), text('x' + codePoint(10) + 'y' + codePoint(0x1F600)))),
                member('b', object(member('c', JsonBoolean.TRUE))))

        when:
        def result = JsonWriter.canonical(root, codePointCount(SWEEP_TEXT), JsonOutput.withBytes(bytesSink))

        then:
        result instanceof JsonWriteResult.Written
        bytesSink.received() == utf8(SWEEP_TEXT)
    }

    def "a canonical write with a written budget of #budget throws IllegalArgumentException and writes nothing"() {
        given:
        def journal = []
        def output = JsonOutput.withBytes(new RecordingByteSink(journal))

        when:
        JsonWriter.canonical(array(), budget, output)

        then:
        thrown(IllegalArgumentException)
        journal.isEmpty()

        where:
        budget << [0L, -1L, JsonLimits.MAXIMUM_REPRESENTABLE_CODE_POINTS + 1L]
    }

    def "an ordinary writer with a written budget of #budget throws IllegalArgumentException and writes nothing"() {
        given:
        def journal = []
        def output = JsonOutput.withBytes(new RecordingByteSink(journal))

        when:
        JsonWriter.ordinary(budget, output)

        then:
        thrown(IllegalArgumentException)
        journal.isEmpty()

        where:
        budget << [0L, -1L, JsonLimits.MAXIMUM_REPRESENTABLE_CODE_POINTS + 1L]
    }

    def "the written width of #scenario inside a value is accepted at its exact budget and refused one code point short"() {
        given:
        def root = array(text('a' + codePoint(character)))
        def exactBudget = 5L + width
        def shortSink = new RecordingByteSink([])

        when:
        def exact = JsonWriter.canonical(root, exactBudget, JsonOutput.bytes())
        def refused = JsonWriter.canonical(root, exactBudget - 1, JsonOutput.withBytes(shortSink))

        then:
        verifyAll {
            exact instanceof JsonWriteResult.Written
            codePointCount(new String(writtenBytes(exact), 'UTF-8')) == exactBudget
            refused == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
            codePointCount(new String(shortSink.received(), 'UTF-8')) < exactBudget
            shortSink.sealCalls == 0
        }

        where:
        scenario             | character | width
        'a quotation mark'   | 0x22      | 2
        'a backslash'        | 0x5C      | 2
        'a backspace'        | 0x08      | 2
        'a form feed'        | 0x0C      | 2
        'a line feed'        | 0x0A      | 2
        'a carriage return'  | 0x0D      | 2
        'a tab'              | 0x09      | 2
        'a NUL'              | 0x00      | 6
        'a unit separator'   | 0x1F      | 6
        'a space'            | 0x20      | 1
        'a solidus'          | 0x2F      | 1
        'a delete control'   | 0x7F      | 1
        'a line separator'   | 0x2028    | 1
        'a supplementary one'| 0x1F600   | 1
    }

    def "the written width of #scenario inside a member name is accepted at its exact budget and refused one code point short"() {
        given:
        def root = object(member('a' + codePoint(character), JsonNull.NULL))
        def exactBudget = 10L + width
        def shortSink = new RecordingByteSink([])

        when:
        def exact = JsonWriter.canonical(root, exactBudget, JsonOutput.bytes())
        def refused = JsonWriter.canonical(root, exactBudget - 1, JsonOutput.withBytes(shortSink))

        then:
        verifyAll {
            exact instanceof JsonWriteResult.Written
            codePointCount(new String(writtenBytes(exact), 'UTF-8')) == exactBudget
            refused == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
            codePointCount(new String(shortSink.received(), 'UTF-8')) < exactBudget
            shortSink.sealCalls == 0
        }

        where:
        scenario            | character | width
        'a backspace'       | 0x08      | 2
        'a form feed'       | 0x0C      | 2
        'a carriage return' | 0x0D      | 2
        'a tab'             | 0x09      | 2
        'a delete control'  | 0x7F      | 1
        'a line separator'  | 0x2028    | 1
    }

    def "a written budget of exactly the maximum is accepted at both writer entries"() {
        when:
        def canonicalResult = JsonWriter.canonical(array(), JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, JsonOutput.bytes())
        def writer = JsonWriter.ordinary(JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, JsonOutput.bytes())
        def accepted = [writer.emit(JsonToken.START_ARRAY, null), writer.emit(JsonToken.END_ARRAY, null)]

        then:
        verifyAll {
            canonicalResult instanceof JsonWriteResult.Written
            accepted == [true, true]
            writer.finish() instanceof JsonWriteResult.Written
        }
    }
}
