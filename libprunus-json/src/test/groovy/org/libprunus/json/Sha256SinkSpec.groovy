package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.sha256
import static org.libprunus.json.fixture.JsonWritingFixture.utf8

import spock.lang.Specification

class Sha256SinkSpec extends Specification {

    static final String EMPTY_DIGEST = 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'
    static final String ABC_DIGEST = 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad'
    static final int DIGEST_SIZE = 32

    def "a sink that received nothing finishes with the SHA-256 of empty input"() {
        when:
        def digest = Sha256Sink.open().finish()

        then:
        verifyAll {
            digest.size() == DIGEST_SIZE
            HexFormat.of().formatHex(digest.toArray()) == EMPTY_DIGEST
        }
    }

    def "writing the bytes of abc finishes with the published SHA-256 vector"() {
        given:
        def sink = Sha256Sink.open()

        when:
        sink.bindOutput().write(utf8('abc'), 3)

        then:
        HexFormat.of().formatHex(sink.finish().toArray()) == ABC_DIGEST
    }

    def "write uses only the first length bytes of the array"() {
        given:
        def sink = Sha256Sink.open()

        when:
        sink.bindOutput().write(utf8('abcXYZ'), 3)

        then:
        HexFormat.of().formatHex(sink.finish().toArray()) == ABC_DIGEST
    }

    def "writes in several slices digest like one write of their concatenation"() {
        given:
        def sink = Sha256Sink.open()
        def content = new byte[10_000]
        new Random(7).nextBytes(content)

        when:
        def output = sink.bindOutput()
        def offset = 0
        for (int length : sliceLengths) {
            output.write(Arrays.copyOfRange(content, offset, offset + length), length)
            offset += length
        }
        def digest = sink.finish().toArray()

        then:
        offset == content.length
        digest == sha256(content)

        where:
        sliceLengths << [[10_000], [1, 9_999], [4_096, 4_096, 1_808], [3_333, 3_333, 3_334]]
    }

    def "two open sinks keep separate state"() {
        given:
        def first = Sha256Sink.open()
        def second = Sha256Sink.open()

        when:
        first.bindOutput().write(utf8('abc'), 3)
        second.bindOutput().write(utf8('abd'), 3)

        then:
        verifyAll {
            first.finish().toArray() == sha256(utf8('abc'))
            second.finish().toArray() == sha256(utf8('abd'))
        }
    }

    def "a sink bound twice is refused and its first binding keeps digesting"() {
        given:
        def sink = Sha256Sink.open()
        def output = sink.bindOutput()
        output.write(utf8('abc'), 3)

        when:
        sink.bindOutput()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'SHA-256 sink is already bound to an output'
            HexFormat.of().formatHex(sink.finish().toArray()) == ABC_DIGEST
        }
    }
}
