package org.libprunus.ai.cache.encoding

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class FramedBytesSpec extends Specification {
    def "refuses frame length prefixes that put an otherwise valid payload over byte capacity"() {
        given:
        def field = Bytes.copyOf(new byte[Bytes.MAXIMUM_SIZE.intdiv(2)])
        def log = new RefusalLogCapture()

        when:
        FramedBytes.encode(field, field)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Framed bytes exceed the byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'framed bytes')

        cleanup:
        log?.close()
    }

    def "refuses oversized framed text measured in #units"(String units, String character, int count) {
        given:
        def text = character.repeat(count)
        def log = new RefusalLogCapture()

        when:
        FramedBytes.utf8(text)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Framed text exceeds the byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'framed text')

        cleanup:
        log?.close()

        where:
        units          | character | count
        'UTF-16 units' | 'x'       | Bytes.MAXIMUM_SIZE + 1
        'UTF-8 bytes'  | '界'      | Bytes.MAXIMUM_SIZE.intdiv(3) + 1
    }

    def "retains an exact SHA-256 value"() {
        given:
        def bytes = Bytes.copyOf(new byte[32])

        expect:
        FramedBytes.requireSha256(bytes, 'base digest').is(bytes)
    }

    def "refuses an incorrect #size-byte SHA-256 value"(int size) {
        given:
        def bytes = Bytes.copyOf(new byte[size])
        def log = new RefusalLogCapture()

        when:
        FramedBytes.requireSha256(bytes, 'base digest')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Cache digest must be 32 bytes'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'base digest')

        cleanup:
        log?.close()

        where:
        size << [31, 33]
    }
}
