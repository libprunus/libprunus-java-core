package org.libprunus.document.text

import static org.libprunus.document.text.TextDecodeResult.Reason.*

import org.libprunus.document.text.fixture.BorrowedInput
import org.libprunus.document.text.fixture.TextEncoding
import org.libprunus.document.text.fixture.TextRequests
import spock.lang.Specification

class TextDecodingSpec extends Specification {
    def 'decodes all supported byte encodings without changing line endings or a second signature character'() {
        given:
        String text = (encoding.signed ? '\uFEFF' : '') + 'a\r\n𠮷\rb\nc\u0000z'
        def input = new BorrowedInput(encoding.encode(text))
        input.maximumChunk = 1

        when:
        def result = TextDecoding.decode(TextRequests.decode(input).build())

        then:
        verifyAll {
            result == new TextDecodeResult.Decoded(text)
            input.consumed == input.content.length
            !input.closed
        }

        where:
        encoding << TextEncoding.values()
    }

    def 'refuses malformed bytes and unpaired surrogates without returning a decoded prefix'() {
        given:
        byte[] prefix = encoding.encode('a' * 32768)
        byte[] content = Arrays.copyOf(prefix, prefix.length + tail.size())
        System.arraycopy(tail as byte[], 0, content, prefix.length, tail.size())
        def input = new BorrowedInput(content)

        when:
        def result = TextDecoding.decode(TextRequests.decode(input).maximumCharacters(characters).build())

        then:
        verifyAll {
            result == new TextDecodeResult.Refused(INVALID_ENCODING)
            input.consumed == content.length
            !input.closed
        }

        where:
        encoding                   | tail         | characters
        TextEncoding.UNSIGNED_UTF8 | [0xc3, 0x28] | Integer.MAX_VALUE
        TextEncoding.SIGNED_UTF8   | [0xf0, 0x9f] | 1
        TextEncoding.LITTLE_ENDIAN | [0x61]       | Integer.MAX_VALUE
        TextEncoding.LITTLE_ENDIAN | [0x00, 0xd8] | 1
        TextEncoding.BIG_ENDIAN    | [0xdc, 0x00] | Integer.MAX_VALUE
    }

    def 'enforces input bytes and decoded UTF16 units independently'() {
        given:
        def input = new BorrowedInput(TextEncoding.SIGNED_UTF8.encode('𠮷a'))
        def request = TextRequests.decode(input).maximumInputBytes(bytes).maximumCharacters(units).build()

        when:
        def result = TextDecoding.decode(request)

        then:
        verifyAll {
            result == expected
            input.consumed == consumed
            input.endProbes == endProbes
            !input.closed
        }

        where:
        bytes | units || consumed | endProbes | expected
        9     | 4     || 8        | 1         | new TextDecodeResult.Decoded('𠮷a')
        8     | 3     || 8        | 1         | new TextDecodeResult.Decoded('𠮷a')
        7     | 2     || 8        | 0         | new TextDecodeResult.Refused(INPUT_LIMIT)
        1     | 0     || 2        | 0         | new TextDecodeResult.Refused(INPUT_LIMIT)
        8     | 2     || 8        | 1         | new TextDecodeResult.Refused(CHARACTER_LIMIT)
        8     | 1     || 8        | 1         | new TextDecodeResult.Refused(CHARACTER_LIMIT)
    }

    def 'the first excess byte wins even if the first byte is malformed'() {
        given:
        def input = new BorrowedInput([0xff, 1, 2, 3] as byte[])

        when:
        def result = TextDecoding.decode(TextRequests.decode(input).maximumInputBytes(1).build())

        then:
        verifyAll {
            result == new TextDecodeResult.Refused(INPUT_LIMIT)
            input.consumed == 2
            input.endProbes == 0
            !input.closed
        }
    }

    def 'cancels at a bounded read checkpoint and leaves the remaining stream to its owner'() {
        given:
        def input = new BorrowedInput(new byte[32768])
        input.maximumChunk = 7
        int atCancellation = -1
        def request = TextRequests.decode(input).cancelled {
            if (input.consumed < threshold) return false
            if (atCancellation < 0) atCancellation = input.consumed
            true
        }.build()

        when:
        def result = TextDecoding.decode(request)

        then:
        verifyAll {
            result == new TextDecodeResult.Cancelled()
            atCancellation >= threshold
            input.consumed == atCancellation
            input.consumed < input.content.length
            !input.closed
        }

        where:
        threshold << [0, 1]
    }

    def 'cancellation after EOF suppresses the decoded result'() {
        given:
        def input = new BorrowedInput(TextEncoding.SIGNED_UTF8.encode('End'))
        def request = TextRequests.decode(input).cancelled { input.endProbes > 0 }.build()

        when:
        def result = TextDecoding.decode(request)

        then:
        verifyAll {
            result == new TextDecodeResult.Cancelled()
            input.endProbes == 1
            !input.closed
        }
    }

    def 'propagates the original read failure including an exact limit EOF probe'() {
        given:
        def input = new BorrowedInput(TextEncoding.UNSIGNED_UTF8.encode('Complete'))
        input.failureAt = offset

        when:
        TextDecoding.decode(TextRequests.decode(input).maximumInputBytes(input.content.length).build())

        then:
        IOException failure = thrown()
        verifyAll {
            failure.is(input.failure)
            input.consumed == offset
            !input.closed
        }

        where:
        offset << [3, 'Complete'.length()]
    }
}
