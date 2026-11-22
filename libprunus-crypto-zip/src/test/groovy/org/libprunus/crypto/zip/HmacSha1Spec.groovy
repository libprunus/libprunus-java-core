package org.libprunus.crypto.zip

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.crypto.zip.fixture.JdkOracles.hex
import static org.libprunus.crypto.zip.fixture.JdkOracles.hmacSha1

import spock.lang.Specification

class HmacSha1Spec extends Specification {

    private static final int BLOCK_BYTES = 64
    private static final int DIGEST_BYTES = 20
    private static final int UNTOUCHED_BYTES = 3
    private static final byte UNTOUCHED = 0x7F
    private static final int PATTERN_MULTIPLIER = 7
    private static final int PATTERN_INCREMENT = 3
    private static final int TRAILING_KEY_BYTES = 5
    private static final byte[] MESSAGE = "message to authenticate".getBytes(UTF_8)
    private static final byte[] SECOND_MESSAGE = "a second message".getBytes(UTF_8)

    private static byte[] patternBytes(int length) {
        def bytes = new byte[length]
        length.times { bytes[it] = (byte) (it * PATTERN_MULTIPLIER + PATTERN_INCREMENT) }
        bytes
    }

    def "finish over a #label key slice equals the JDK HmacSHA1"() {
        given:
        def source = patternBytes(offset + length + TRAILING_KEY_BYTES)
        def hmac = new HmacSha1(source, offset, length)
        def code = new byte[DIGEST_BYTES]
        def expectedHex = hex(hmacSha1(Arrays.copyOfRange(source, offset, offset + length), MESSAGE))

        when:
        hmac.update(MESSAGE, 0, MESSAGE.length)
        hmac.finish(code, 0)

        then:
        def codeHex = hex(code)
        codeHex == expectedHex

        cleanup:
        hmac.close()

        where:
        label                                  || offset || length
        "empty"                                || 0      || 0
        "20-byte"                              || 0      || DIGEST_BYTES
        "exactly one block"                    || 0      || BLOCK_BYTES
        "one byte over the block"              || 0      || BLOCK_BYTES + 1
        "several blocks"                       || 0      || 3 * BLOCK_BYTES
        "empty at a non-zero offset"           || 10     || 0
        "20-byte at a non-zero offset"         || 10     || DIGEST_BYTES
        "over-the-block at a non-zero offset"  || 5      || BLOCK_BYTES + 6
    }

    def "finish twice over a #keyBytes-byte key gives each message the code of a fresh HmacSHA1"() {
        given:
        def key = patternBytes(keyBytes)
        def hmac = new HmacSha1(key, 0, key.length)
        def first = new byte[DIGEST_BYTES]
        def second = new byte[DIGEST_BYTES]
        def expectedFirstHex = hex(hmacSha1(key, MESSAGE))
        def expectedSecondHex = hex(hmacSha1(key, SECOND_MESSAGE))

        when:
        hmac.update(MESSAGE, 0, MESSAGE.length)
        hmac.finish(first, 0)
        hmac.update(SECOND_MESSAGE, 0, SECOND_MESSAGE.length)
        hmac.finish(second, 0)

        then:
        verifyAll {
            hex(first) == expectedFirstHex
            hex(second) == expectedSecondHex
        }

        cleanup:
        hmac.close()

        where:
        keyBytes << [DIGEST_BYTES, BLOCK_BYTES + 1]
    }

    def "update over bytes at offset #offset and length #length authenticates only that sub-range"() {
        given:
        def key = patternBytes(DIGEST_BYTES)
        def hmac = new HmacSha1(key, 0, key.length)
        def code = new byte[DIGEST_BYTES]
        def expectedHex = hex(hmacSha1(key, Arrays.copyOfRange(MESSAGE, offset, offset + length)))

        when:
        hmac.update(MESSAGE, offset, length)
        hmac.finish(code, 0)

        then:
        def codeHex = hex(code)
        codeHex == expectedHex

        cleanup:
        hmac.close()

        where:
        offset | length
        0      | MESSAGE.length
        5      | 10
        7      | MESSAGE.length - 7
    }

    def "finish writes the code at the given offset and leaves the surrounding bytes untouched"() {
        given:
        def key = patternBytes(DIGEST_BYTES)
        def hmac = new HmacSha1(key, 0, key.length)
        def output = new byte[UNTOUCHED_BYTES + DIGEST_BYTES + UNTOUCHED_BYTES]
        Arrays.fill(output, UNTOUCHED)
        def expectedHex = hex(hmacSha1(key, MESSAGE))

        when:
        hmac.update(MESSAGE, 0, MESSAGE.length)
        hmac.finish(output, UNTOUCHED_BYTES)

        then:
        def writtenHex = hex(Arrays.copyOfRange(output, UNTOUCHED_BYTES, UNTOUCHED_BYTES + DIGEST_BYTES))
        verifyAll {
            writtenHex == expectedHex
            output[0..<UNTOUCHED_BYTES].every { it == UNTOUCHED }
            output[(UNTOUCHED_BYTES + DIGEST_BYTES)..<output.length].every { it == UNTOUCHED }
        }

        cleanup:
        hmac.close()
    }

    def "close zeroes the inner and the outer key pad"() {
        given:
        def key = patternBytes(DIGEST_BYTES)
        def hmac = new HmacSha1(key, 0, key.length)
        def innerBefore = hmac.innerPad.clone()
        def outerBefore = hmac.outerPad.clone()

        when:
        hmac.close()

        then:
        verifyAll {
            innerBefore.any { it != 0 }
            outerBefore.any { it != 0 }
            hmac.innerPad.length == BLOCK_BYTES
            hmac.outerPad.length == BLOCK_BYTES
            hmac.innerPad.every { it == 0 }
            hmac.outerPad.every { it == 0 }
        }
    }
}
