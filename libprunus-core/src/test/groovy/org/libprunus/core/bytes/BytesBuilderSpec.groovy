package org.libprunus.core.bytes

import static org.libprunus.core.bytes.fixture.BytesFixture.appendFrom

import java.nio.ByteBuffer
import org.libprunus.core.bytes.fixture.BytesFixture
import org.libprunus.core.text.Utf8
import spock.lang.Isolated
import spock.lang.Specification

@Isolated
class BytesBuilderSpec extends Specification {

    static final int MAXIMUM_SIZE = Bytes.MAXIMUM_SIZE
    static final int LARGE_HINT = 4_194_304
    static final int SMALL_HINT = 4

    def "capacity hints of zero, one byte and exactly the maximum size are accepted and the builder starts empty"() {
        when:
        def builder = BytesBuilder.withCapacityHint(hint)

        then:
        builder.size() == 0

        where:
        hint << [0, 1, MAXIMUM_SIZE]
    }

    def "a capacity hint one byte beyond the default is accepted at the raised bound and seals empty"() {
        given:
        int limit = MAXIMUM_SIZE + 1

        when:
        def builder = BytesBuilder.withCapacityHint(limit, limit)

        then:
        builder.seal().size() == 0
    }

    def "an explicit zero byte limit starts empty and refuses a nonempty append without changing the builder"() {
        given:
        def builder = BytesBuilder.withCapacityHint(0, 0)
        def source = [9] as byte[]

        when:
        builder.append(source, 0, source.length)

        then:
        thrown(IllegalArgumentException)
        verifyAll {
            builder.size() == 0
            builder.seal().size() == 0
        }
    }

    def "a raised limit admits #overload past the default and seals an immutable snapshot at the limit"() {
        given:
        def builder = BytesBuilder.withCapacityHint(1, MAXIMUM_SIZE + 1)
        builder.append([5] as byte[], 0, 1)
        def source = BytesFixture.overBound()
        source[1] = 6
        source[MAXIMUM_SIZE] = 7
        def buffer = ByteBuffer.wrap(source).position(1)

        when:
        appendFrom(builder, overload, buffer)
        source[1] = 9
        def sealed = builder.seal()

        then:
        verifyAll {
            sealed.size() == MAXIMUM_SIZE + 1
            sealed.asReadOnlyBuffer().get(0) == (byte) 5
            sealed.asReadOnlyBuffer().get(1) == (byte) 6
            sealed.asReadOnlyBuffer().get(MAXIMUM_SIZE) == (byte) 7
            buffer.position() == expectedPosition
        }

        where:
        overload || expectedPosition
        'array'  || 1
        'buffer' || MAXIMUM_SIZE + 1
    }

    def "appending arrays and buffers in turn keeps their order and reports the running size"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        def first = [1, 2, 3] as byte[]
        def second = [9, 8, 7, 6, 5] as byte[]
        def third = ByteBuffer.wrap([4, 4] as byte[])

        when:
        builder.append(first, 0, first.length)
        def sizeAfterFirst = builder.size()
        builder.append(second, 1, 3)
        def sizeAfterSecond = builder.size()
        builder.append(third)
        def sealed = builder.seal()

        then:
        verifyAll {
            sizeAfterFirst == 3
            sizeAfterSecond == 6
            sealed.toArray() == ([1, 2, 3, 8, 7, 6, 4, 4] as byte[])
            sealed.size() == 8
        }
    }

    def "a new builder is empty and seals to an empty carrier"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)

        when:
        def sizeBefore = builder.size()
        def sealed = builder.seal()

        then:
        sizeBefore == 0
        sealed.size() == 0
    }

    def "appending a zero-length slice leaves size and content unchanged"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        builder.append([5, 6] as byte[], 0, 2)

        when:
        builder.append([7] as byte[], 0, 0)
        def sealed = builder.seal()

        then:
        sealed.toArray() == ([5, 6] as byte[])
    }

    def "appending a buffer copies its remaining bytes, advances the source position and leaves its limit and content"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        def source = ByteBuffer.wrap([0, 1, 2, 3, 4, 5] as byte[])
        source.position(2)
        source.limit(5)

        when:
        builder.append(source)
        def sealed = builder.seal()

        then:
        verifyAll {
            sealed.toArray() == ([2, 3, 4] as byte[])
            source.position() == 5
            source.limit() == 5
            source.array() == ([0, 1, 2, 3, 4, 5] as byte[])
        }
    }

    def "appending a read-only view of a carrier copies its content and leaves the carrier unchanged"() {
        given:
        def carrier = Bytes.copyOf(BytesFixture.patterned(300))
        def view = carrier.asReadOnlyBuffer()
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)

        when:
        builder.append(view)
        def sealed = builder.seal()

        then:
        verifyAll {
            view.isReadOnly()
            view.remaining() == 0
            sealed.toArray() == BytesFixture.patterned(300)
            carrier.toArray() == BytesFixture.patterned(300)
        }
    }

    def "changing the source array after an append does not change the sealed content"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        def source = [1, 2, 3] as byte[]
        builder.append(source, 0, 3)

        when:
        source[0] = 99
        def sealed = builder.seal()

        then:
        sealed.toArray() == ([1, 2, 3] as byte[])
    }

    def "a length-prefixed text of #scenario follows earlier content with a big-endian length and its exact UTF-8 bytes"() {
        given:
        def builder = BytesBuilder.withCapacityHint(0)
        builder.append([9] as byte[], 0, 1)

        when:
        def result = builder.appendLengthPrefixedUtf8(text)
        def size = builder.size()
        def content = builder.seal().toArray().collect { it & 0xFF }

        then:
        verifyAll {
            result == Utf8.Complete.INSTANCE
            size == 5 + payload.size()
            content == [9, 0, 0, 0, payload.size()] + payload
        }

        where:
        scenario                      | text       || payload
        'empty text'                  | ''         || []
        'one ASCII scalar'            | 'a'        || [0x61]
        'a two-byte scalar'           | 'é'        || [0xC3, 0xA9]
        'a three-byte scalar'         | '€'        || [0xE2, 0x82, 0xAC]
        'a supplementary scalar'      | '😀'       || [0xF0, 0x9F, 0x98, 0x80]
        'mixed scalar widths'         | 'a€😀é'    || [0x61, 0xE2, 0x82, 0xAC, 0xF0, 0x9F, 0x98, 0x80, 0xC3, 0xA9]
    }

    def "a length-prefixed text is written at the exact byte limit and one byte less is refused with the earlier content unchanged"() {
        given:
        def builder = BytesBuilder.withCapacityHint(0, available)
        builder.append([9] as byte[], 0, 1)

        when:
        def result = builder.appendLengthPrefixedUtf8(text)
        def size = builder.size()
        def content = builder.seal().toArray().collect { it & 0xFF }

        then:
        verifyAll {
            result == expected
            size == expectedContent.size()
            content == expectedContent
        }

        where:
        text      | available || expected                       | expectedContent
        '😀'      | 9         || Utf8.Complete.INSTANCE          | [9, 0, 0, 0, 4, 0xF0, 0x9F, 0x98, 0x80]
        '😀'      | 8         || Utf8.Refused.BYTE_LIMIT_EXCEEDED | [9]
        ''        | 5         || Utf8.Complete.INSTANCE          | [9, 0, 0, 0, 0]
        ''        | 4         || Utf8.Refused.BYTE_LIMIT_EXCEEDED | [9]
        'é'       | 7         || Utf8.Complete.INSTANCE          | [9, 0, 0, 0, 2, 0xC3, 0xA9]
    }

    def "a length-prefixed text reports the first refusal in scan order and leaves the earlier content unchanged"() {
        given:
        def builder = BytesBuilder.withCapacityHint(0, available)
        builder.append([9] as byte[], 0, 1)

        when:
        def result = builder.appendLengthPrefixedUtf8(text)
        def size = builder.size()
        def content = builder.seal().toArray().collect { it & 0xFF }

        then:
        verifyAll {
            result == expected
            size == 1
            content == [9]
        }

        where:
        text           | available || expected
        'é\ud800'      | 6         || Utf8.Refused.BYTE_LIMIT_EXCEEDED
        'é\ud800'      | 8         || Utf8.Refused.MALFORMED_UTF16
        '\ud800'       | 5         || Utf8.Refused.MALFORMED_UTF16
        '\ud800'       | 4         || Utf8.Refused.BYTE_LIMIT_EXCEEDED
        'a\udc00b'     | 100       || Utf8.Refused.MALFORMED_UTF16
        '\udc00\ud800' | 100       || Utf8.Refused.MALFORMED_UTF16
    }

    def "appending one byte at a time reallocates only logarithmically often"() {
        given:
        def builder = BytesBuilder.withCapacityHint(0)
        def storages = Collections.newSetFromMap(new IdentityHashMap())

        when:
        1000.times {
            builder.append([1] as byte[], 0, 1)
            storages << builder.@stage.@storage
        }

        then:
        storages.size() <= 8
    }

    def "sealing keeps the full content in order after growth across many appends"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        def chunk = BytesFixture.patterned(1_000)
        for (int index = 0; index < 50; index++) {
            builder.append(chunk, 0, chunk.length)
        }

        when:
        def content = builder.seal().toArray()

        then:
        content.length == 50_000
        (0..<50).every { Arrays.equals(Arrays.copyOfRange(content, it * 1_000, (it + 1) * 1_000), chunk) }
    }

    def "growth accepts content of exactly the maximum size"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        def content = BytesFixture.atBound()

        when:
        builder.append(content, 0, content.length)
        def size = builder.size()
        def sealed = builder.seal()

        then:
        size == MAXIMUM_SIZE
        sealed.size() == MAXIMUM_SIZE
    }

    def "appending one byte over the bound throws IllegalArgumentException and keeps the earlier content"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        def atBound = BytesFixture.atBound()
        atBound[0] = 11
        atBound[atBound.length - 1] = 13
        builder.append(atBound, 0, atBound.length)

        when:
        builder.append([1] as byte[], 0, 1)

        then:
        thrown(IllegalArgumentException)
        def size = builder.size()
        def content = builder.seal().toArray()
        verifyAll {
            size == MAXIMUM_SIZE
            content.length == MAXIMUM_SIZE
            content[0] == (byte) 11
            content[MAXIMUM_SIZE - 1] == (byte) 13
        }
    }

    def "one append larger than the bound throws IllegalArgumentException and leaves an empty builder"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        def overBound = BytesFixture.overBound()

        when:
        builder.append(overBound, 0, overBound.length)

        then:
        thrown(IllegalArgumentException)
        def size = builder.size()
        def sealed = builder.seal()
        verifyAll {
            size == 0
            sealed.size() == 0
        }
    }

    def "a buffer append past the bound throws IllegalArgumentException and keeps the earlier content"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        builder.append([1, 2, 3] as byte[], 0, 3)
        def source = ByteBuffer.wrap(BytesFixture.atBound())

        when:
        builder.append(source)

        then:
        thrown(IllegalArgumentException)
        verifyAll {
            source.position() == 0
            builder.seal().toArray() == ([1, 2, 3] as byte[])
        }
    }

    def "a small capacity hint does not limit the content"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        def content = BytesFixture.patterned(100_000)

        when:
        builder.append(content, 0, content.length)
        def sealed = builder.seal().toArray()
        int expectedLength = content.length
        int sealedLength = sealed.length
        int mismatchIndex = Arrays.mismatch(content, sealed)

        then:
        verifyAll {
            sealedLength == expectedLength
            mismatchIndex == -1
        }
    }

    def "a capacity hint is not a limit, appending beyond a large hint succeeds"() {
        given:
        def builder = BytesBuilder.withCapacityHint(LARGE_HINT)
        def content = repeatedBytePattern(LARGE_HINT + 1)

        when:
        builder.append(content, 0, content.length)
        def sealed = builder.seal()

        then:
        sealed.size() == LARGE_HINT + 1
    }

    private static byte[] repeatedBytePattern(int size) {
        byte[] period = BytesFixture.patterned(256)
        byte[] content = Arrays.copyOf(period, size)
        for (int filled = period.length; filled < size; filled *= 2) {
            System.arraycopy(content, 0, content, filled, Math.min(filled, size - filled))
        }
        content
    }

    def "encodeInto writes the exact UTF-8 bytes of #scenario at the offset and returns the next offset"() {
        given:
        def target = new byte[prefix.size() + expected.size() + 1]
        target[0] = 0x55
        def untouched = target.length - 1

        when:
        int end = BytesBuilder.encodeInto(input, target, prefix.size())

        then:
        verifyAll {
            end == prefix.size() + expected.size()
            target.toList().subList(prefix.size(), end).collect { it & 0xFF } == expected
            target[untouched] == (byte) 0
            target[0] == (byte) 0x55
        }

        where:
        scenario                 | input            | prefix || expected
        'empty text'             | ''               | [0]    || []
        'the last one-byte unit' | '\u007f'         | [0]    || [0x7F]
        'the first two-byte unit'| '\u0080'         | [0]    || [0xC2, 0x80]
        'the last two-byte unit' | '߿'              | [0, 0] || [0xDF, 0xBF]
        'the first three-byte unit'| 'ࠀ'            | [0]    || [0xE0, 0xA0, 0x80]
        'the last BMP unit'      | '\uffff'         | [0]    || [0xEF, 0xBF, 0xBF]
        'the first supplementary scalar' | '\ud800\udc00' | [0] || [0xF0, 0x90, 0x80, 0x80]
        'the last scalar'        | '\udbff\udfff'  | [0]    || [0xF4, 0x8F, 0xBF, 0xBF]
    }
}
