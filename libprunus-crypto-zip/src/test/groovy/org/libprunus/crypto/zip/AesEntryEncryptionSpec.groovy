package org.libprunus.crypto.zip

import static org.libprunus.crypto.zip.fixture.JdkOracles.aesEcb
import static org.libprunus.crypto.zip.fixture.JdkOracles.hex
import static org.libprunus.crypto.zip.fixture.JdkOracles.pbkdf2
import static org.libprunus.crypto.zip.fixture.JdkOracles.sha256Hex
import static org.libprunus.crypto.zip.fixture.ZipRaw.AES_DERIVED_BYTES
import static org.libprunus.crypto.zip.fixture.ZipRaw.AES_KEY_BYTES
import static org.libprunus.crypto.zip.fixture.ZipRaw.AES_PBKDF2_ITERATIONS
import static org.libprunus.crypto.zip.fixture.ZipRaw.AES_SALT_LENGTH
import static org.libprunus.crypto.zip.fixture.ZipRaw.AES_VERIFIER_BYTES
import static org.libprunus.crypto.zip.fixture.ZipRaw.AES_VERIFIER_OFFSET
import static org.libprunus.crypto.zip.fixture.ZipTestValues.PASSWORD
import static org.libprunus.crypto.zip.fixture.ZipTestValues.PASSWORD_BEYOND_HMAC_BLOCK
import static org.libprunus.crypto.zip.fixture.ZipTestValues.PASSWORD_UNICODE_MESSAGE
import static org.libprunus.crypto.zip.fixture.ZipTestValues.UNPAIRED_HIGH_SURROGATE
import static org.libprunus.crypto.zip.fixture.ZipTestValues.UNPAIRED_LOW_SURROGATE

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import org.libprunus.crypto.zip.fixture.FixedRandom
import spock.lang.Specification

class AesEntryEncryptionSpec extends Specification {

    private static final int CIPHER_BLOCK_BYTES = 16
    private static final int KEYSTREAM_REFILL_BYTES = 1024
    private static final int WARM_UP_BYTES = 32
    private static final long COUNTER_BELOW_32_BIT_CARRY = 0xFFFFFFFFL
    private static final long COUNTER_BELOW_40_BIT_CARRY = 0xFFFFFFFFFFL
    private static final String EMOJI = "😀"
    private static final byte[] SALT = (0..<AES_SALT_LENGTH).collect { (byte) (it * 11 + 5) } as byte[]

    private AesEntryEncryption encryption

    def cleanup() {
        encryption?.close()
    }

    private AesEntryEncryption started(String password = PASSWORD) {
        encryption = AesEntryEncryption.start(password.toCharArray(), new FixedRandom(SALT))
        encryption
    }

    private static byte[] derivedFor(String password) {
        pbkdf2(password.toCharArray(), SALT, AES_PBKDF2_ITERATIONS, AES_DERIVED_BYTES)
    }

    private static byte[] expectedKeystream(byte[] key, long startCounter, int length) {
        int blocks = (length + CIPHER_BLOCK_BYTES - 1).intdiv(CIPHER_BLOCK_BYTES)
        def counterBlocks = ByteBuffer.allocate(blocks * CIPHER_BLOCK_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        blocks.times { counterBlocks.putLong(startCounter + it + 1).putLong(0L) }
        Arrays.copyOf(aesEcb(key, counterBlocks.array()), length)
    }

    def "start draws a fresh salt for each entry"() {
        when:
        def first = AesEntryEncryption.start(PASSWORD.toCharArray(), new SecureRandom())
        def second = AesEntryEncryption.start(PASSWORD.toCharArray(), new SecureRandom())

        then:
        hex(Arrays.copyOfRange(first.prefix, 0, AES_SALT_LENGTH)) != hex(Arrays.copyOfRange(second.prefix, 0, AES_SALT_LENGTH))

        cleanup:
        first.close()
        second.close()
    }

    def "start keeps the drawn salt and derives the verifier from the UTF-8 form of a #label password"() {
        given:
        def derived = derivedFor(password)
        def expectedSaltHex = hex(SALT)
        def expectedVerifierHex = hex(Arrays.copyOfRange(derived, AES_VERIFIER_OFFSET, AES_VERIFIER_OFFSET + AES_VERIFIER_BYTES))

        when:
        def entry = started(password)

        then:
        def storedSaltHex = hex(Arrays.copyOfRange(entry.prefix, 0, AES_SALT_LENGTH))
        def storedVerifierHex = hex(Arrays.copyOfRange(entry.prefix, AES_SALT_LENGTH, entry.prefix.length))
        verifyAll {
            storedSaltHex == expectedSaltHex
            storedVerifierHex == expectedVerifierHex
        }

        where:
        label            || password
        "ASCII"          || PASSWORD
        "multi-byte"     || PASSWORD_BEYOND_HMAC_BLOCK
        "surrogate pair" || "pass" + EMOJI + "word"
    }

    def "start refuses a password with #label"() {
        when:
        AesEntryEncryption.start(password.toCharArray(), new SecureRandom())

        then:
        def exception = thrown(IllegalArgumentException)
        exception.message == PASSWORD_UNICODE_MESSAGE

        where:
        label                        || password
        "an unpaired high surrogate" || "ab" + UNPAIRED_HIGH_SURROGATE + "cd"
        "an unpaired low surrogate"  || "ab" + UNPAIRED_LOW_SURROGATE + "cd"
    }

    def "encrypt from counter #startCounter in chunks #chunks xors the data with AES-ECB over little-endian 64-bit counter blocks"() {
        given:
        def entry = started()
        def key = Arrays.copyOf(derivedFor(PASSWORD), AES_KEY_BYTES)
        def total = chunks.sum()
        def data = new byte[total]
        def expectedDigest = sha256Hex(expectedKeystream(key, startCounter, total))
        entry.@counter = startCounter

        when:
        int offset = 0
        chunks.each {
            entry.encrypt(data, offset, it)
            offset += it
        }

        then:
        def actualDigest = sha256Hex(data)
        actualDigest == expectedDigest

        where:
        startCounter                 | chunks
        0L                           | [2 * KEYSTREAM_REFILL_BYTES]
        0L                           | [1, KEYSTREAM_REFILL_BYTES - 1, 1, KEYSTREAM_REFILL_BYTES + 1]
        COUNTER_BELOW_32_BIT_CARRY   | [2 * KEYSTREAM_REFILL_BYTES]
        COUNTER_BELOW_32_BIT_CARRY   | [100, 2 * KEYSTREAM_REFILL_BYTES - 100]
        COUNTER_BELOW_40_BIT_CARRY   | [2 * KEYSTREAM_REFILL_BYTES]
    }

    def "close zeroes the keystream, the counter blocks and the counter that encrypt had filled"() {
        given:
        def entry = started()
        entry.encrypt(new byte[WARM_UP_BYTES], 0, WARM_UP_BYTES)
        def keystreamWasFilled = entry.keystream.any { it != 0 }
        def counterBlocksWereFilled = entry.counterBlocks.any { it != 0 }

        when:
        entry.close()

        then:
        def keystreamZeroed = entry.keystream.every { it == 0 }
        def counterBlocksZeroed = entry.counterBlocks.every { it == 0 }
        verifyAll {
            keystreamWasFilled
            counterBlocksWereFilled
            entry.keystream.length == KEYSTREAM_REFILL_BYTES
            entry.counterBlocks.length == KEYSTREAM_REFILL_BYTES
            keystreamZeroed
            counterBlocksZeroed
            entry.counter == 0L
        }
    }

    def "close zeroes the key pads of the HMAC that authenticates the entry"() {
        given:
        def entry = started()
        def innerWasFilled = entry.authentication.innerPad.any { it != 0 }
        def outerWasFilled = entry.authentication.outerPad.any { it != 0 }

        when:
        entry.close()

        then:
        def innerZeroed = entry.authentication.innerPad.every { it == 0 }
        def outerZeroed = entry.authentication.outerPad.every { it == 0 }
        verifyAll {
            innerWasFilled
            outerWasFilled
            innerZeroed
            outerZeroed
        }
    }

    def "isWellFormed of #label is #expected"() {
        expect:
        AesEntryEncryption.isWellFormed(text.toCharArray()) == expected

        where:
        label                                  || text                                              || expected
        "an empty password"                    || ""                                                || true
        "plain ASCII"                          || "abc"                                             || true
        "a valid pair"                         || "a" + EMOJI + "b"                                 || true
        "two valid pairs"                      || EMOJI + EMOJI                                     || true
        "a lone high surrogate"                || "ab" + UNPAIRED_HIGH_SURROGATE + "cd"             || false
        "a lone low surrogate"                 || "ab" + UNPAIRED_LOW_SURROGATE + "cd"              || false
        "a trailing high surrogate"            || "ab" + UNPAIRED_HIGH_SURROGATE                    || false
        "a leading low surrogate"              || UNPAIRED_LOW_SURROGATE + "ab"                     || false
        "a reversed pair"                      || UNPAIRED_LOW_SURROGATE + UNPAIRED_HIGH_SURROGATE  || false
        "a high surrogate before a valid pair" || UNPAIRED_HIGH_SURROGATE + EMOJI                   || false
        "a valid pair before a low surrogate"  || EMOJI + UNPAIRED_LOW_SURROGATE                    || false
    }
}
