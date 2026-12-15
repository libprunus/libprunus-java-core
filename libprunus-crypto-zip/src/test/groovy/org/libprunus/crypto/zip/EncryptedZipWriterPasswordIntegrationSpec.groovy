package org.libprunus.crypto.zip

import static org.libprunus.crypto.zip.ZipEncryption.AES_256
import static org.libprunus.crypto.zip.ZipEncryption.ZIP_CRYPTO
import static org.libprunus.crypto.zip.ZipWriterRule.NONEMPTY_PASSWORD
import static org.libprunus.crypto.zip.fixture.JdkOracles.*
import static org.libprunus.crypto.zip.fixture.ZipArchives.*
import static org.libprunus.crypto.zip.fixture.ZipRaw.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.MODIFIED
import static org.libprunus.crypto.zip.fixture.ZipTestValues.PASSWORD
import static org.libprunus.crypto.zip.fixture.ZipTestValues.textContent

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import net.lingala.zip4j.crypto.engine.ZipCryptoEngine
import spock.lang.Specification
import spock.lang.TempDir

class EncryptedZipWriterPasswordIntegrationSpec extends Specification {

    private static final String ENTRY_NAME = "payload.txt"
    private static final int AES_BLOCK_BYTES = 16
    private static final int DOS_TIME_HIGH_BYTE_SHIFT = 8

    @TempDir
    Path directory

    def "add with the nonempty rule omitted writes an authenticated AES entry for an #label password and the payload decrypts"() {
        given:
        def payload = textContent()

        when:
        def archive = archiveWithoutNonemptyRule(AES_256, password, payload)

        then:
        def entries = entriesOf(archive, headersOf(directory, archive))
        entries*.name == [ENTRY_NAME]
        def entry = entries.first()
        def derived = pbkdf2(password.toCharArray(), saltOf(archive, entry), AES_PBKDF2_ITERATIONS, AES_DERIVED_BYTES)
        def encryptionKey = Arrays.copyOf(derived, AES_KEY_BYTES)
        def authenticationKey = Arrays.copyOfRange(derived, AES_KEY_BYTES, AES_VERIFIER_OFFSET)
        def authenticationStart = entry.dataStart + entry.dataLength - AES_AUTHENTICATION_CODE_BYTES
        def ciphertext = Arrays.copyOfRange(archive, entry.dataStart + AES_SALT_LENGTH + AES_VERIFIER_BYTES, authenticationStart)
        def storedAuthentication = Arrays.copyOfRange(archive, authenticationStart, authenticationStart + AES_AUTHENTICATION_CODE_BYTES)
        def expectedAuthentication = Arrays.copyOf(hmacSha1(authenticationKey, ciphertext), AES_AUTHENTICATION_CODE_BYTES)
        verifyAll {
            hex(verifierOf(archive, entry)) == hex(Arrays.copyOfRange(derived, AES_VERIFIER_OFFSET, AES_DERIVED_BYTES))
            hex(storedAuthentication) == hex(expectedAuthentication)
            sha256Hex(inflate(decryptAes(ciphertext, encryptionKey))) == sha256Hex(payload)
        }

        where:
        label       || password
        "empty"     || ""
        "existing"  || PASSWORD
    }

    def "add with the nonempty rule omitted writes a ZipCrypto entry for an #label password and the payload decrypts with its recorded CRC"() {
        given:
        def payload = textContent()

        when:
        def archive = archiveWithoutNonemptyRule(ZIP_CRYPTO, password, payload)

        then:
        def entries = entriesOf(archive, headersOf(directory, archive))
        entries*.name == [ENTRY_NAME]
        def entry = entries.first()
        def decrypted = decryptZipCrypto(archive, entry.dataStart, entry.dataLength, password.toCharArray())
        def compressed = Arrays.copyOfRange(decrypted, ZIP_CRYPTO_HEADER_BYTES, decrypted.length)
        def plain = inflate(compressed)
        verifyAll {
            (decrypted[ZIP_CRYPTO_HEADER_BYTES - 1] & 0xFF) == (entry.localTime >>> DOS_TIME_HIGH_BYTE_SHIFT)
            crcOf(plain) == entry.descriptorCrc
            sha256Hex(plain) == sha256Hex(payload)
        }

        where:
        label       || password
        "empty"     || ""
        "existing"  || PASSWORD
    }

    private static byte[] archiveWithoutNonemptyRule(ZipEncryption encryption, String password, byte[] payload) {
        def rules = EnumSet.allOf(ZipWriterRule)
        rules.remove(NONEMPTY_PASSWORD)
        def target = new ByteArrayOutputStream()
        secret(password).withCloseable { secretText ->
            EncryptedZipWriter.open(target, secretText, encryption, rules).withCloseable { writer ->
                writer.add(ENTRY_NAME, MODIFIED, new ByteArrayInputStream(payload))
            }
        }
        target.toByteArray()
    }

    private static byte[] decryptAes(byte[] ciphertext, byte[] key) {
        int blocks = (ciphertext.length + AES_BLOCK_BYTES - 1).intdiv(AES_BLOCK_BYTES)
        def counters = ByteBuffer.allocate(blocks * AES_BLOCK_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        blocks.times { counters.putLong(it + 1L).putLong(0L) }
        def keystream = aesEcb(key, counters.array())
        byte[] plain = new byte[ciphertext.length]
        for (int index = 0; index < plain.length; index++) {
            plain[index] = (byte) (ciphertext[index] ^ keystream[index])
        }
        plain
    }

    private static byte[] decryptZipCrypto(byte[] archive, int offset, int length, char[] password) {
        def engine = new ZipCryptoEngine()
        engine.initKeys(password, true)
        byte[] plain = new byte[length]
        for (int index = 0; index < length; index++) {
            byte decrypted = (byte) (archive[offset + index] ^ engine.decryptByte())
            engine.updateKeys(decrypted)
            plain[index] = decrypted
        }
        plain
    }

    private static byte[] inflate(byte[] compressed) {
        def inflater = new Inflater(true)
        try {
            new InflaterInputStream(new ByteArrayInputStream(compressed), inflater).withCloseable { it.readAllBytes() }
        } finally {
            inflater.end()
        }
    }
}
