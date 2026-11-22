package org.libprunus.crypto.zip.fixture

import static java.nio.charset.StandardCharsets.UTF_8

import java.time.LocalDateTime

final class ZipTestValues {

    static final String CLOSED_MESSAGE = "The zip writer has been closed"
    static final String FAILED_MESSAGE = "The zip writer has failed"
    static final String ASCII_PASSWORD_MESSAGE = "A ZipCrypto password must be ASCII"
    static final String EMPTY_PASSWORD_MESSAGE = "A zip password must not be empty"
    static final String PASSWORD_UNICODE_MESSAGE = "A zip password must be well-formed Unicode"
    static final String TIME_MESSAGE = "A zip entry time must lie between 1980 and 2107"
    static final String NAME_REFUSAL_PREFIX = "Not a valid entry name: "
    static final String UNICODE_REASON = "it is not well-formed Unicode"
    static final String NAME_UNICODE_MESSAGE = NAME_REFUSAL_PREFIX + UNICODE_REASON
    static final String NAME_DUPLICATE_MESSAGE = NAME_REFUSAL_PREFIX + "it duplicates an earlier entry"
    static final String CONTENT_FAILURE_MESSAGE = "content stream failed"
    static final String TARGET_FAILURE_MESSAGE = "target stream failed"

    static final String PASSWORD = "unit-test passphrase 7"
    static final String WRONG_PASSWORD = "unit-test passphrase 8"
    static final String PASSWORD_BEYOND_HMAC_BLOCK = "さくらの木々" * 5
    static final String PASSWORD_WITH_SURROGATE_PAIR = "pass😀word"
    static final String UNPAIRED_HIGH_SURROGATE = "\uD800"
    static final String UNPAIRED_LOW_SURROGATE = "\uDC00"

    static final LocalDateTime MODIFIED = LocalDateTime.of(2024, 5, 17, 9, 30, 12)

    static final int INCOMPRESSIBLE_BYTES = 200_000
    static final int PATTERN_REPEATS = 40_000
    static final long RANDOM_SEED = 20261119L

    private static final byte[] TEXT_CONTENT = "first line\nsecond line\n".getBytes(UTF_8)
    private static final byte[] INCOMPRESSIBLE_CONTENT = randomBytes(INCOMPRESSIBLE_BYTES)
    private static final byte[] PATTERN_CONTENT = ("lorem ipsum " * PATTERN_REPEATS).getBytes(UTF_8)
    private static final byte[] MULTIBYTE_CONTENT = "春夏秋冬の天気記録".getBytes(UTF_8)

    static byte[] textContent() {
        TEXT_CONTENT.clone()
    }

    static byte[] incompressibleContent() {
        INCOMPRESSIBLE_CONTENT.clone()
    }

    static Map<String, byte[]> sampleEntries() {
        Collections.unmodifiableMap([
            "notes.txt"   : TEXT_CONTENT.clone(),
            "empty.bin"   : new byte[0],
            "記録/資料.txt"   : MULTIBYTE_CONTENT.clone(),
            "random.bin"  : INCOMPRESSIBLE_CONTENT.clone(),
            "pattern.txt" : PATTERN_CONTENT.clone()
        ])
    }

    private static byte[] randomBytes(int length) {
        def bytes = new byte[length]
        new Random(RANDOM_SEED).nextBytes(bytes)
        bytes
    }
}
