package org.libprunus.crypto.zip

import static org.libprunus.crypto.zip.ZipEncryption.AES_256
import static org.libprunus.crypto.zip.ZipEncryption.ZIP_CRYPTO
import static org.libprunus.crypto.zip.fixture.JdkOracles.hex
import static org.libprunus.crypto.zip.fixture.JdkOracles.pbkdf2
import static org.libprunus.crypto.zip.fixture.ZipArchives.*
import static org.libprunus.crypto.zip.fixture.ZipRaw.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.*

import java.nio.file.Path
import net.lingala.zip4j.crypto.engine.ZipCryptoEngine
import net.lingala.zip4j.io.inputstream.ZipInputStream
import net.lingala.zip4j.model.LocalFileHeader
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.AesVersion
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.libprunus.crypto.zip.fixture.RawEntry
import spock.lang.Specification
import spock.lang.TempDir

class EncryptedZipWriterFormatIntegrationSpec extends Specification {

    private static final int AES_VERSION_NEEDED = 51
    private static final int ZIP_CRYPTO_VERSION_NEEDED = 45
    private static final int LOCAL_FLAGS = 0x0809
    private static final byte[] ZIP64_EXTRA_BOTH_SIZES_ZERO = new byte[16]
    // Seven data bytes of the 0x9901 extra per the WinZip AES Encryption Information page (AE-1 and AE-2, revision of 2009-01-30).
    private static final byte[] AES_EXTRA_AE2_STRENGTH_256_DEFLATE = [2, 0, 0x41, 0x45, 3, 8, 0] as byte[]

    @TempDir
    Path directory

    def "add writes #encryption local headers a forward-only reader can follow through the data descriptors"() {
        given:
        def sample = sampleEntries()
        def streamed = new LinkedHashMap<String, byte[]>()

        when:
        def archive = archiveOf(encryption, PASSWORD, sample)
        new ZipInputStream(new ByteArrayInputStream(archive), PASSWORD.toCharArray()).withCloseable { stream ->
            LocalFileHeader header
            while ((header = stream.nextEntry) != null) {
                streamed[header.fileName] = stream.readAllBytes()
            }
        }

        then:
        def actualSummary = describe(streamed)
        def expectedSummary = describe(sample)
        verifyAll {
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "add stores AES_256 entries as method 99 with AE-2, strength 256, deflate, zero CRC and the encrypted, data descriptor and UTF-8 name flags"() {
        given:
        def sample = sampleEntries()

        when:
        def headers = headersOf(directory, archiveOf(AES_256, PASSWORD, sample))

        then:
        headers.size() == sample.size()
        verifyAll {
            headers*.fileName == sample.keySet().toList()
            headers.every { it.encrypted && it.encryptionMethod == EncryptionMethod.AES }
            headers.every { it.compressionMethod == CompressionMethod.AES_INTERNAL_ONLY }
            headers.every { it.aesExtraDataRecord.aesVersion == AesVersion.TWO }
            headers.every { it.aesExtraDataRecord.vendorID == "AE" }
            headers.every { it.aesExtraDataRecord.aesKeyStrength == AesKeyStrength.KEY_STRENGTH_256 }
            headers.every { it.aesExtraDataRecord.compressionMethod == CompressionMethod.DEFLATE }
            headers.every { it.crc == 0L }
            headers.every { it.dataDescriptorExists && it.fileNameUTF8Encoded }
        }
    }

    def "add stores ZIP_CRYPTO entries encrypted, deflated, with the real CRC-32 and the data descriptor and UTF-8 name flags"() {
        given:
        def sample = sampleEntries()

        when:
        def headers = headersOf(directory, archiveOf(ZIP_CRYPTO, PASSWORD, sample))

        then:
        headers.size() == sample.size()
        verifyAll {
            headers*.fileName == sample.keySet().toList()
            headers.every { it.encrypted && it.encryptionMethod == EncryptionMethod.ZIP_STANDARD }
            headers.every { it.aesExtraDataRecord == null }
            headers.every { it.compressionMethod == CompressionMethod.DEFLATE }
            headers.every { it.crc == crcOf(sample[it.fileName]) }
            headers.any { it.crc != 0L }
            headers.every { it.dataDescriptorExists && it.fileNameUTF8Encoded }
        }
    }

    def "add stores #encryption entries with version needed #version and version made by #version on host 0"() {
        given:
        def sample = sampleEntries()

        when:
        def archive = archiveOf(encryption, PASSWORD, sample)
        def headers = headersOf(directory, archive)
        def rawEntries = entriesOf(archive, headers)

        then:
        headers.size() == sample.size()
        rawEntries.size() == headers.size()
        verifyAll {
            headers.every { it.versionNeededToExtract == version }
            headers.every { it.versionMadeBy == version }
            rawEntries.every { it.localVersionNeeded == version }
        }

        where:
        encryption || version
        AES_256    || AES_VERSION_NEEDED
        ZIP_CRYPTO || ZIP_CRYPTO_VERSION_NEEDED
    }

    def "add records each #encryption entry's sizes as its content length and its data region between the local header and the descriptor"() {
        given:
        def sample = sampleEntries()

        when:
        def archive = archiveOf(encryption, PASSWORD, sample)
        def headers = headersOf(directory, archive)
        def rawEntries = entriesOf(archive, headers)

        then:
        headers.size() == sample.size()
        rawEntries.size() == headers.size()
        verifyAll {
            rawEntries*.name == headers*.fileName
            headers.every { it.uncompressedSize == sample[it.fileName].length }
            headers*.compressedSize == rawEntries*.dataLength*.longValue()
            rawEntries.every { it.descriptorCompressedSize == it.dataLength }
            rawEntries.every { it.descriptorUncompressedSize == sample[it.name].length }
            headers*.crc == rawEntries*.descriptorCrc
            rawEntries.find { it.name == "empty.bin" }.dataLength == emptyEntryFraming + emptyDeflateLength()
            headers.find { it.fileName == "pattern.txt" }.compressedSize < sample["pattern.txt"].length
        }

        where:
        encryption || emptyEntryFraming
        AES_256    || AES_FRAMING_BYTES
        ZIP_CRYPTO || ZIP_CRYPTO_HEADER_BYTES
    }

    def "add writes the first #encryption local header with flags, zero sizes and CRC, method #method, extras #extraIds and a ZIP64 descriptor"() {
        given:
        def sample = sampleEntries()

        when:
        def archive = archiveOf(encryption, PASSWORD, sample)
        def rawEntries = entriesOf(archive, headersOf(directory, archive))
        def first = rawEntries.first()

        then:
        !rawEntries.isEmpty()
        verifyAll {
            first.localFlags == LOCAL_FLAGS
            first.localMethod == method
            first.localCrc == 0L
            first.localCompressedSize == 0L
            first.localUncompressedSize == 0L
            first.extras.keySet().toList() == extraIds
            Arrays.equals(first.extras[ZIP64_EXTRA_ID], ZIP64_EXTRA_BOTH_SIZES_ZERO)
            first.descriptorSignature == DESCRIPTOR_SIGNATURE
        }

        where:
        encryption || method || extraIds
        AES_256    || 99     || [ZIP64_EXTRA_ID, AES_EXTRA_ID]
        ZIP_CRYPTO || 8      || [ZIP64_EXTRA_ID]
    }

    def "add writes the AES_256 local header extra 0x9901 with data size 7, AE-2, vendor AE, strength 3 and deflate"() {
        given:
        def sample = sampleEntries()

        when:
        def archive = archiveOf(AES_256, PASSWORD, sample)
        def rawEntries = entriesOf(archive, headersOf(directory, archive))

        then:
        !rawEntries.isEmpty()
        rawEntries.every { Arrays.equals(it.extras[AES_EXTRA_ID], AES_EXTRA_AE2_STRENGTH_256_DEFLATE) }
    }

    def "add gives two AES_256 entries with identical content different salts and verifiers derived from each salt and the password"() {
        given:
        def entries = ["first.txt": textContent(), "second.txt": textContent()]

        when:
        def archive = archiveOf(AES_256, PASSWORD, entries)
        def headers = headersOf(directory, archive)
        def rawEntries = entriesOf(archive, headers)

        then:
        headers.size() == entries.size()
        rawEntries*.name == headers*.fileName
        def salts = rawEntries.collect { saltOf(archive, it) }
        def storedVerifiers = rawEntries.collect { hex(verifierOf(archive, it)) }
        def derivedVerifiers = salts.collect { derivedVerifier(it) }
        verifyAll {
            hex(salts[0]) != hex(salts[1])
            storedVerifiers == derivedVerifiers
        }
    }

    def "add encrypts the ZipCrypto header so that its last plain byte is the high byte of the entry time"() {
        given:
        def entries = ["first.txt": textContent()]

        when:
        def archive = archiveOf(ZIP_CRYPTO, PASSWORD, entries)
        def rawEntries = entriesOf(archive, headersOf(directory, archive))

        then:
        rawEntries.size() == entries.size()
        def plainHeader = decryptedHeader(archive, rawEntries.first())
        (plainHeader[ZIP_CRYPTO_HEADER_BYTES - 1] & 0xFF) == ((rawEntries.first().localTime >> 8) & 0xFF)
    }

    def "add gives two ZipCrypto entries with the same time and content different encryption headers"() {
        given:
        def entries = ["first.txt": textContent(), "second.txt": textContent()]

        when:
        def archive = archiveOf(ZIP_CRYPTO, PASSWORD, entries)
        def rawEntries = entriesOf(archive, headersOf(directory, archive))

        then:
        rawEntries.size() == entries.size()
        def encryptionHeaders = rawEntries.collect {
            hex(Arrays.copyOfRange(archive, it.dataStart, it.dataStart + ZIP_CRYPTO_HEADER_BYTES))
        }
        encryptionHeaders[0] != encryptionHeaders[1]
    }

    def "add writes #encryption central headers whose only extras are #extraIds"() {
        given:
        def sample = sampleEntries()

        when:
        def archive = archiveOf(encryption, PASSWORD, sample)

        then:
        def centralExtras = centralExtraIds(archive)
        verifyAll {
            centralExtras.size() == sample.size()
            centralExtras.every { it == extraIds }
        }

        where:
        encryption || extraIds
        AES_256    || [AES_EXTRA_ID]
        ZIP_CRYPTO || []
    }

    private static String derivedVerifier(byte[] salt) {
        def derived = pbkdf2(PASSWORD.toCharArray(), salt, AES_PBKDF2_ITERATIONS, AES_DERIVED_BYTES)
        hex(Arrays.copyOfRange(derived, AES_VERIFIER_OFFSET, AES_DERIVED_BYTES))
    }

    private static byte[] decryptedHeader(byte[] archive, RawEntry entry) {
        def engine = new ZipCryptoEngine()
        engine.initKeys(PASSWORD.toCharArray(), true)
        def plain = new byte[ZIP_CRYPTO_HEADER_BYTES]
        for (int index = 0; index < plain.length; index++) {
            byte decrypted = (byte) (archive[entry.dataStart + index] ^ engine.decryptByte())
            engine.updateKeys(decrypted)
            plain[index] = decrypted
        }
        plain
    }
}
