package org.libprunus.core.bytes

import java.nio.ByteBuffer
import java.nio.ReadOnlyBufferException
import java.nio.charset.StandardCharsets
import org.libprunus.core.bytes.fixture.BytesFixture
import org.libprunus.core.bytes.fixture.RefusalLog
import spock.lang.Isolated
import spock.lang.Specification

@Isolated
class BytesSpec extends Specification {

    static final int MAXIMUM_SIZE = Bytes.MAXIMUM_SIZE
    static final int PUBLISHED_MAXIMUM_SIZE = 33_554_432
    static final int SHORT_CARRIER_SIZE = 16
    private static final String PRIVATE_CONTENT = 'private-copy-content'

    def "the published maximum size is exactly 32 MiB"() {
        expect:
        MAXIMUM_SIZE == PUBLISHED_MAXIMUM_SIZE
    }

    def "copyOf accepts zero, short and exactly-at-bound arrays and reports their size and content"() {
        given:
        def source = new byte[length]
        if (length > 0) {
            source[0] = 7
            source[length - 1] = 9
        }

        when:
        def bytes = Bytes.copyOf(source)
        def copy = bytes.toArray()
        def identical = Arrays.equals(copy, source)

        then:
        verifyAll {
            bytes.size() == length
            copy.length == length
            identical
        }

        where:
        length << [0, 3, MAXIMUM_SIZE]
    }

    def "copyOf at a raised limit snapshots one byte beyond the default"() {
        given:
        def source = BytesFixture.overBound()
        def last = source.length - 1
        source[last] = 9

        when:
        def bytes = Bytes.copyOf(source, source.length)
        source[last] = 7

        then:
        verifyAll {
            bytes.size() == MAXIMUM_SIZE + 1
            bytes.asReadOnlyBuffer().get(last) == (byte) 9
        }
    }

    def "copyOf refuses one byte beyond the default and writes one redacted refusal"() {
        given:
        def source = BytesFixture.overBound()
        def sentinel = PRIVATE_CONTENT.getBytes(StandardCharsets.UTF_8)
        System.arraycopy(sentinel, 0, source, 0, sentinel.length)
        def log = new RefusalLog()

        when:
        Bytes.copyOf(source)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == "Bytes length ${source.length} exceeds the bound ${MAXIMUM_SIZE}"
            log.recordedOnly('byte storage refused: rule=BYTE_LIMIT operation=copyOf')
        }

        cleanup:
        log?.close()
    }

    def "copyOf refuses an array one byte beyond a lowered limit and names the length and limit"() {
        given:
        def source = [7, 8] as byte[]
        int maximumBytes = 1

        when:
        Bytes.copyOf(source, maximumBytes)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Bytes length 2 exceeds the bound 1'
            source == ([7, 8] as byte[])
        }
    }

    def "copyOf refuses a configured maximum of #maximumBytes and logs the configuration rule once"() {
        given:
        def source = [7] as byte[]
        def log = new RefusalLog()

        when:
        Bytes.copyOf(source, maximumBytes)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'maximumBytes out of range'
            source == ([7] as byte[])
            log.recordedOnly('byte storage refused: rule=BYTE_LIMIT_CONFIGURATION operation=copyOf')
        }

        cleanup:
        log?.close()

        where:
        maximumBytes << [-1, Integer.MAX_VALUE - 7]
    }

    def "copyOf accepts the highest supported configured byte limit"() {
        given:
        def source = [7] as byte[]
        def log = new RefusalLog()

        when:
        def bytes = Bytes.copyOf(source, Integer.MAX_VALUE - 8)

        then:
        bytes.toArray() == source
        log.isEmpty()

        cleanup:
        log?.close()
    }

    def "changing the source array after copyOf leaves the snapshot unchanged"() {
        given:
        def source = [1, 2, 3] as byte[]
        def bytes = Bytes.copyOf(source)

        when:
        source[0] = 99
        source[2] = 98

        then:
        verifyAll {
            bytes.toArray() == [1, 2, 3] as byte[]
            bytes.asReadOnlyBuffer().get(0) == (byte) 1
        }
    }

    def "size reports the UTF-8 byte count of a supplementary-character text rather than its code point or char count"() {
        given:
        def text = "aé中😀".toString()
        def encoded = text.getBytes(StandardCharsets.UTF_8)

        when:
        def size = Bytes.copyOf(encoded).size()

        then:
        verifyAll {
            size == 10
            size != text.codePointCount(0, text.length())
            size != text.length()
        }
    }

    def "size reports the number of bytes in a carrier of #carrierSize bytes"() {
        given:
        def carrier = Bytes.copyOf(new byte[carrierSize])

        when:
        def size = carrier.size()

        then:
        size == carrierSize

        where:
        carrierSize << [SHORT_CARRIER_SIZE, MAXIMUM_SIZE]
    }

    def "asReadOnlyBuffer returns views that each report read-only"() {
        given:
        def bytes = Bytes.copyOf([10, 20, 30, 40] as byte[])

        when:
        def first = bytes.asReadOnlyBuffer()
        def second = bytes.asReadOnlyBuffer()

        then:
        verifyAll {
            first.isReadOnly()
            second.isReadOnly()
        }
    }

    def "moving one view's cursor leaves another view of the same Bytes at its position"() {
        given:
        def bytes = Bytes.copyOf([10, 20, 30, 40] as byte[])
        def first = bytes.asReadOnlyBuffer()
        def second = bytes.asReadOnlyBuffer()

        when:
        first.get()
        first.get()

        then:
        verifyAll {
            first.position() == 2
            second.position() == 0
            second.remaining() == 4
        }
    }

    def "put on a view throws ReadOnlyBufferException and leaves the content and the other view's cursor unchanged"() {
        given:
        def bytes = Bytes.copyOf([10, 20, 30, 40] as byte[])
        def refused = bytes.asReadOnlyBuffer()
        def other = bytes.asReadOnlyBuffer()

        when:
        refused.put((byte) 77)

        then:
        thrown(ReadOnlyBufferException)
        verifyAll {
            bytes.toArray() == [10, 20, 30, 40] as byte[]
            refused.position() == 0
            other.position() == 0
        }
    }

    def "asReadOnlyBuffer starts every view at position zero with limit equal to size even after an earlier view was consumed"() {
        given:
        def bytes = Bytes.copyOf([1, 2, 3] as byte[])
        def consumed = bytes.asReadOnlyBuffer()
        consumed.position(consumed.limit())

        when:
        def fresh = bytes.asReadOnlyBuffer()

        then:
        verifyAll {
            fresh.position() == 0
            fresh.limit() == 3
            fresh.get(2) == (byte) 3
            consumed.remaining() == 0
        }
    }

    def "toArray returns independent copies so changing one leaves the Bytes and the other copy unchanged"() {
        given:
        def bytes = Bytes.copyOf([5, 6, 7] as byte[])

        when:
        def first = bytes.toArray()
        def second = bytes.toArray()
        first[0] = 100

        then:
        verifyAll {
            second == [5, 6, 7] as byte[]
            bytes.toArray() == [5, 6, 7] as byte[]
            bytes.asReadOnlyBuffer().get(0) == (byte) 5
        }
    }

    def "Bytes copied from two separate arrays with the same content are equal and share a hashCode"() {
        when:
        def first = Bytes.copyOf(content as byte[])
        def second = Bytes.copyOf((content as byte[]).clone())

        then:
        verifyAll {
            first == second
            second == first
            first.hashCode() == second.hashCode()
        }

        where:
        content << [[], [4, 5, 6], [-1, 0, 127, -128, 55, 66, 77, 88]]
    }

    def "Bytes are not equal to #description"() {
        expect:
        verifyAll {
            !base.equals(other)
            other == null || !other.equals(base)
        }

        where:
        description                              | base                                | other
        "Bytes with one differing byte"          | Bytes.copyOf([1, 2, 3] as byte[])   | Bytes.copyOf([1, 2, 4] as byte[])
        "a Bytes that is a prefix of it"         | Bytes.copyOf([1, 2, 3] as byte[])   | Bytes.copyOf([1, 2] as byte[])
        "a Bytes it is a prefix of"              | Bytes.copyOf([1, 2] as byte[])      | Bytes.copyOf([1, 2, 3] as byte[])
        "null"                                   | Bytes.copyOf([1, 2, 3] as byte[])   | null
        "a ByteBuffer with the same content"     | Bytes.copyOf([1, 2, 3] as byte[])   | ByteBuffer.wrap([1, 2, 3] as byte[])
    }

    def "hashCode is the content hash that starts at one and folds the bytes from the last to the first"() {
        expect:
        Bytes.copyOf(content as byte[]).hashCode() == contentHash(content as byte[])

        where:
        content << [[], [0], [1], [1, 2, 3], [3, 2, 1], [-1, 0, 127, -128, 55]]
    }

    def "equals and hashCode leave a view taken after the calls at position zero with all bytes remaining"() {
        given:
        def bytes = Bytes.copyOf([1, 2, 3, 4] as byte[])
        def other = Bytes.copyOf([1, 2, 3, 4] as byte[])

        when:
        def equal = bytes == other
        def hash = bytes.hashCode()
        def view = bytes.asReadOnlyBuffer()

        then:
        verifyAll {
            equal
            hash == other.hashCode()
            view.position() == 0
            view.remaining() == bytes.size()
        }
    }

    private static int contentHash(byte[] content) {
        int hash = 1
        for (int index = content.length - 1; index >= 0; index--) {
            hash = 31 * hash + content[index]
        }
        hash
    }
}
