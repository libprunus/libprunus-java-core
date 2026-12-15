package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.array
import static org.libprunus.json.fixture.JsonWritingFixture.sha256
import static org.libprunus.json.fixture.JsonWritingFixture.text
import static org.libprunus.json.fixture.JsonWritingFixture.utf8
import static org.libprunus.json.fixture.JsonWritingFixture.writtenBytes

import spock.lang.Specification

class JsonOutputSpec extends Specification {

    def "the public bytes output seals what was written into the carrier in order"() {
        given:
        def output = JsonOutput.bytes()
        def first = [1, 2, 3, 4] as byte[]
        def second = [9, 8, 7] as byte[]

        when:
        output.write(first, 3)
        output.write(second, 3)
        def result = output.complete()

        then:
        verifyAll {
            result instanceof JsonWriteResult.Written
            writtenBytes(result) == ([1, 2, 3, 9, 8, 7] as byte[])
        }
    }

    def "write hands exactly the first length bytes of the array to the byte sink and the digest sink alike"() {
        given:
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def digestSink = new RecordingUtf8Sink(journal, 'digest')
        def output = JsonOutput.withBytesAndDigestSink(bytesSink, digestSink)
        def scratch = [5, 6, 7, 8, 9] as byte[]

        when:
        output.write(scratch, 3)

        then:
        verifyAll {
            bytesSink.received() == ([5, 6, 7] as byte[])
            digestSink.received() == ([5, 6, 7] as byte[])
            journal == ['bytes:write:3', 'digest:write:3']
            bytesSink.sealCalls == 0
        }
    }

    def "write on a digest-only output reaches the digest sink alone"() {
        given:
        def journal = []
        def digestSink = new RecordingUtf8Sink(journal, 'digest')
        def output = JsonOutput.withDigestSink(digestSink)

        when:
        output.write([1, 2] as byte[], 2)
        def result = output.complete()

        then:
        verifyAll {
            result == new JsonWriteResult.Digested()
            journal == ['digest:write:2']
            digestSink.received() == ([1, 2] as byte[])
        }
    }

    def "completing a bytes-only output seals once and returns the sealed carrier"() {
        given:
        def bytesSink = new RecordingByteSink([])
        def output = JsonOutput.withBytes(bytesSink)
        output.write([4, 5] as byte[], 2)

        when:
        def result = output.complete()

        then:
        verifyAll {
            result instanceof JsonWriteResult.Written
            writtenBytes(result) == ([4, 5] as byte[])
            bytesSink.sealCalls == 1
        }
    }

    def "completing a bytes-and-digest output returns the bytes and leaves the digest to the caller"() {
        given:
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def digestSink = new RecordingUtf8Sink(journal, 'digest')
        def output = JsonOutput.withBytesAndDigestSink(bytesSink, digestSink)
        output.write([4, 5] as byte[], 2)

        when:
        def result = output.complete()

        then:
        verifyAll {
            result instanceof JsonWriteResult.Written
            bytesSink.sealCalls == 1
            digestSink.slices.size() == 1
        }
    }

    def "the public bytes-and-digest output gives the bytes and a digest of the same sequence"() {
        given:
        def digestSink = Sha256Sink.open()
        def output = JsonOutput.bytesAndDigest(digestSink)

        when:
        def result = JsonWriter.canonical(array(text('é')), 1_000L, output)

        then:
        verifyAll {
            writtenBytes(result) == utf8('["é"]')
            digestSink.finish().toArray() == sha256(utf8('["é"]'))
        }
    }

    def "the public digest-only output returns Digested and the digest of the canonical bytes"() {
        given:
        def digestSink = Sha256Sink.open()

        when:
        def result = JsonWriter.canonical(array(text('é')), 1_000L, JsonOutput.digestOnly(digestSink))

        then:
        verifyAll {
            result == new JsonWriteResult.Digested()
            digestSink.finish().toArray() == sha256(utf8('["é"]'))
        }
    }
}
