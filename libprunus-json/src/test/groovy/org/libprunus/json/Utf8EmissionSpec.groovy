package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.codePoint
import static org.libprunus.json.fixture.JsonWritingFixture.utf8

import spock.lang.Specification

class Utf8EmissionSpec extends Specification {

    private static final int SCRATCH_BYTES = 4096
    private static final long AMPLE = 100_000L

    private static List<byte[]> emitted(JsonToken token, String text, boolean canonical = false) {
        def sink = new RecordingByteSink([])
        def output = JsonOutput.withBytes(sink)
        def emitter = canonical ? JsonEmitter.canonical(AMPLE, output) : new JsonEmitter(AMPLE, output)
        emitter.emit(token, text)
        sink.slices
    }

    private static byte[] joined(List<byte[]> slices) {
        def collected = new ByteArrayOutputStream()
        slices.each { collected.write(it, 0, it.length) }
        collected.toByteArray()
    }

    def "a quoted character of #name is written as the UTF-8 bytes of its code point"() {
        when:
        def bytes = joined(emitted(JsonToken.STRING, text, true))

        then:
        bytes == utf8('"' + text + '"')

        where:
        name                      | text
        'the largest one byte'    | codePoint(0x7F)
        'the smallest two byte'   | codePoint(0x80)
        'the largest two byte'    | codePoint(0x7FF)
        'the smallest three byte' | codePoint(0x800)
        'the largest BMP'         | codePoint(0xFFFD)
        'the smallest four byte'  | codePoint(0x10000)
        'the largest four byte'   | codePoint(0x10FFFD)
    }

    def "ASCII longer than the scratch array is written in slices of the scratch size and a final remainder"() {
        given:
        def literal = '1' + '0' * (SCRATCH_BYTES + 903)

        when:
        def slices = emitted(JsonToken.NUMBER, literal)

        then:
        verifyAll {
            slices*.length == [SCRATCH_BYTES, 904]
            joined(slices) == utf8(literal)
        }
    }

    def "ASCII of exactly the scratch size is written in one slice"() {
        given:
        def literal = '1' + '0' * (SCRATCH_BYTES - 1)

        expect:
        emitted(JsonToken.NUMBER, literal)*.length == [SCRATCH_BYTES]
    }

    def "quoted text flushes the scratch array only when the next character does not fit"() {
        given:
        def text = 'a' * filler + character

        when:
        def slices = emitted(JsonToken.STRING, text, true)

        then:
        verifyAll {
            slices*.length == [1] + expectedLengths + [1]
            joined(slices) == utf8('"' + text + '"')
        }

        where:
        filler | character                                 || expectedLengths
        4094   | 'é'                                       || [SCRATCH_BYTES]
        4095   | 'é'                                       || [4095, 2]
        4093   | codePoint(0x1F600)    || [4093, 4]
        4092   | codePoint(0x1F600)    || [SCRATCH_BYTES]
        4093   | '€'                                       || [SCRATCH_BYTES]
        4094   | '€'                                       || [4094, 3]
    }
}
