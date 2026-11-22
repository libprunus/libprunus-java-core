package org.libprunus.crypto.zip

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.crypto.zip.fixture.JdkOracles.hex
import static org.libprunus.crypto.zip.fixture.JdkOracles.pbkdf2

import spock.lang.Specification

class Pbkdf2HmacSha1Spec extends Specification {

    private static final int HMAC_BLOCK_BYTES = 64
    private static final byte[] SALT = "0123456789abcdef".getBytes(UTF_8)
    private static final Map<String, String> PASSWORDS = [
        "empty"                         : "",
        "ASCII"                         : "password",
        "exactly one HMAC block"        : "a" * HMAC_BLOCK_BYTES,
        "one byte over the HMAC block"  : "a" * (HMAC_BLOCK_BYTES + 1),
        "multi-byte beyond the block"   : "さくらの木々" * 5
    ]

    private static final int SHA1_DIGEST_BYTES = 20
    private static final int RFC_NUL_VECTOR_BYTES = 16
    private static final int RFC_LONG_VECTOR_BYTES = 25

    def "derive of a #label password into #outputBytes bytes over #iterations iterations equals the JDK PBKDF2WithHmacSHA1"() {
        given:
        def passwordBytes = password.getBytes(UTF_8)
        def hmac = new HmacSha1(passwordBytes, 0, passwordBytes.length)
        def output = new byte[outputBytes]
        def expectedHex = hex(pbkdf2(password.toCharArray(), SALT, iterations, outputBytes))

        when:
        Pbkdf2HmacSha1.derive(hmac, SALT, iterations, output)

        then:
        def derivedHex = hex(output)
        derivedHex == expectedHex

        cleanup:
        hmac.close()

        where:
        [passwordEntry, outputBytes, iterations] << [PASSWORDS.entrySet().toList(), [20, 66, 41], [1, 1000]].combinations()
        label = passwordEntry.key
        password = passwordEntry.value
    }

    // Official RFC 6070 vectors, as quoted in CPython 3.13.5, Lib/test/test_hashlib.py (pbkdf2_test_vectors, pbkdf2_results["sha1"]).
    def "derive of the RFC 6070 vector with password #label, #iterations iterations and #outputBytes bytes yields the published bytes"() {
        given:
        def hmac = new HmacSha1(password, 0, password.length)
        def output = new byte[outputBytes]

        when:
        Pbkdf2HmacSha1.derive(hmac, salt, iterations, output)

        then:
        def derivedHex = hex(output)
        derivedHex == publishedHex

        cleanup:
        hmac.close()

        where:
        label                     | password                                            | salt                                                          | iterations | outputBytes           || publishedHex
        "password"                | "password".getBytes(UTF_8)                          | "salt".getBytes(UTF_8)                                        | 1          | SHA1_DIGEST_BYTES     || "0c60c80f961f0e71f3a9b524af6012062fe037a6"
        "password"                | "password".getBytes(UTF_8)                          | "salt".getBytes(UTF_8)                                        | 2          | SHA1_DIGEST_BYTES     || "ea6c014dc72d6f8ccd1ed92ace1d41f0d8de8957"
        "password"                | "password".getBytes(UTF_8)                          | "salt".getBytes(UTF_8)                                        | 4096       | SHA1_DIGEST_BYTES     || "4b007901b765489abead49d926f721d065a429c1"
        "passwordPASSWORDpassword" | "passwordPASSWORDpassword".getBytes(UTF_8)         | "saltSALTsaltSALTsaltSALTsaltSALTsalt".getBytes(UTF_8)        | 4096       | RFC_LONG_VECTOR_BYTES || "3d2eec4fe41c849b80c8d83662c0e44a8b291a964cf2f07038"
        "pass NUL word"           | ("pass" + (char) 0 + "word").getBytes(UTF_8)        | ("sa" + (char) 0 + "lt").getBytes(UTF_8)                      | 4096       | RFC_NUL_VECTOR_BYTES  || "56fa6aa75548099dcc37d7f03425e0c3"
    }
}
