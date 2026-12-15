package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.BACKSLASH
import static org.libprunus.json.fixture.JsonWritingFixture.array
import static org.libprunus.json.fixture.JsonWritingFixture.codePoint
import static org.libprunus.json.fixture.JsonWritingFixture.member
import static org.libprunus.json.fixture.JsonWritingFixture.number
import static org.libprunus.json.fixture.JsonWritingFixture.object
import static org.libprunus.json.fixture.JsonWritingFixture.sha256
import static org.libprunus.json.fixture.JsonWritingFixture.text
import static org.libprunus.json.fixture.JsonWritingFixture.unicodeEscape
import static org.libprunus.json.fixture.JsonWritingFixture.utf8
import static org.libprunus.json.fixture.JsonWritingFixture.writtenBytes

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class JsonWriterIntegrationSpec extends Specification {

    def "bytes and digest outputs receive one identical sequence and the digest equals an independent SHA-256"() {
        given:
        def root = object(
                member('z', array(number('1E30'), text('é' + codePoint(0x1F600) + codePoint(10)))),
                member('a', object(member(codePoint(0), JsonNull.NULL))))
        def expected = '{"a":{"' + unicodeEscape(0) + '":null},"z":[1e+30,"é' + codePoint(0x1F600) + BACKSLASH + 'n"]}'
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def digestSink = new RecordingUtf8Sink(journal, 'digest')

        when:
        def result = JsonWriter.canonical(root, 1_000L, JsonOutput.withBytesAndDigestSink(bytesSink, digestSink))

        then:
        verifyAll {
            writtenBytes(result) == utf8(expected)
            bytesSink.slices*.toList() == digestSink.slices*.toList()
            sha256(digestSink.received()) == sha256(utf8(expected))
            bytesSink.received() == utf8(expected)
        }
    }

    def "the public bytes-and-digest, digest-only and bytes-only outputs agree on bytes and digest"() {
        given:
        def root = array(text('a' + codePoint(0x10FFFD)), object(member('k', number('-0'))))
        def digestWithBytes = Sha256Sink.open()
        def digestOnly = Sha256Sink.open()

        when:
        def both = JsonWriter.canonical(root, 1_000L, JsonOutput.bytesAndDigest(digestWithBytes))
        def digested = JsonWriter.canonical(root, 1_000L, JsonOutput.digestOnly(digestOnly))
        def bytesOnly = JsonWriter.canonical(root, 1_000L, JsonOutput.bytes())

        then:
        verifyAll {
            writtenBytes(both) == writtenBytes(bytesOnly)
            digested == new JsonWriteResult.Digested()
            digestWithBytes.finish().toArray() == sha256(writtenBytes(bytesOnly))
            digestOnly.finish().toArray() == sha256(writtenBytes(bytesOnly))
        }
    }

    def "the written bytes are strict UTF-8 that decodes to the expected text"() {
        given:
        def root = array(text(codePoint(0x10FFFD) + codePoint(0xE000) + codePoint(0x80) + 'x'))
        def decoder = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)

        when:
        def decoded = decoder.decode(ByteBuffer.wrap(writtenBytes(JsonWriter.canonical(root, 1_000L, JsonOutput.bytes())))).toString()

        then:
        decoded == '["' + codePoint(0x10FFFD) + codePoint(0xE000) + codePoint(0x80) + 'x"]'
    }

    def "U+0000 in a key and a value is written as an escape that the digest covers"() {
        given:
        def digestSink = Sha256Sink.open()
        def root = object(member('a' + codePoint(0), text(codePoint(0) + 'b')))
        def expected = '{"a' + unicodeEscape(0) + '":"' + unicodeEscape(0) + 'b"}'

        when:
        def result = JsonWriter.canonical(root, 1_000L, JsonOutput.bytesAndDigest(digestSink))

        then:
        verifyAll {
            writtenBytes(result) == utf8(expected)
            !writtenBytes(result).toList().contains((byte) 0)
            digestSink.finish().toArray() == sha256(utf8(expected))
        }
    }

    def "a number outside binary64 range returns NUMBER_OUT_OF_RANGE and no carrier"() {
        when:
        def result = JsonWriter.canonical(object(member('n', number('1e9999999999'))), 1_000L, JsonOutput.bytes())

        then:
        verifyAll {
            result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.NUMBER_OUT_OF_RANGE)
            !(result instanceof JsonWriteResult.Written)
        }
    }

    def "output of four-byte characters filling the maximum written bound fits the carrier exactly as four times the content"() {
        given:
        def contentLength = JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS - 2
        def content = codePoint(0x1F600).repeat(contentLength)
        def root = text(content)

        when:
        def result = JsonWriter.canonical(root, JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, JsonOutput.bytes())

        then:
        verifyAll {
            result instanceof JsonWriteResult.Written
            ((JsonWriteResult.Written) result).utf8().size() == 4L * contentLength + 2
            ((JsonWriteResult.Written) result).utf8().size() <= Bytes.MAXIMUM_SIZE
        }
    }

    def "output one code point beyond the maximum written bound is refused"() {
        given:
        def content = codePoint(0x1F600).repeat(JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS - 1)

        when:
        def result = JsonWriter.canonical(text(content), JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, JsonOutput.bytes())

        then:
        result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
    }
}
