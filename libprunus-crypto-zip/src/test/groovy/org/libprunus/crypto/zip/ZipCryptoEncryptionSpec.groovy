package org.libprunus.crypto.zip

import static org.libprunus.crypto.zip.fixture.ZipTestValues.PASSWORD

import org.libprunus.crypto.zip.fixture.FixedRandom
import spock.lang.Specification

class ZipCryptoEncryptionSpec extends Specification {

    private static final int HEADER_BYTES = 12
    private static final int DOS_TIME = 0x4A5B6C7D
    private static final int WARM_UP_BYTES = 32
    private static final byte[] HEADER_SEED = (0..<HEADER_BYTES).collect { (byte) (it * 7 + 3) } as byte[]

    private ZipCryptoEncryption encryption

    def cleanup() {
        encryption?.close()
    }

    private ZipCryptoEncryption started() {
        encryption = new ZipCryptoEncryption(PASSWORD.toCharArray(), new FixedRandom(HEADER_SEED), DOS_TIME)
        encryption
    }

    def "close zeroes the three key registers that the password and the encrypted data had filled"() {
        given:
        def entry = started()
        entry.encrypt(new byte[WARM_UP_BYTES], 0, WARM_UP_BYTES)
        def registersWereFilled = [entry.keyZero, entry.keyOne, entry.keyTwo].every { it != 0 }

        when:
        entry.close()

        then:
        verifyAll {
            registersWereFilled
            entry.keyZero == 0
            entry.keyOne == 0
            entry.keyTwo == 0
        }
    }
}
