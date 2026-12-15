package org.libprunus.crypto.zip

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.crypto.zip.ZipEncryption.AES_256
import static org.libprunus.crypto.zip.ZipEncryption.ZIP_CRYPTO
import static org.libprunus.crypto.zip.ZipWriterRule.*
import static org.libprunus.crypto.zip.fixture.JdkOracles.hex
import static org.libprunus.crypto.zip.fixture.JdkOracles.pbkdf2
import static org.libprunus.crypto.zip.fixture.ZipArchives.*
import static org.libprunus.crypto.zip.fixture.ZipRaw.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.*

import java.nio.file.Path
import java.time.LocalDateTime
import java.util.logging.Level
import net.lingala.zip4j.crypto.engine.ZipCryptoEngine
import net.lingala.zip4j.io.inputstream.ZipInputStream
import net.lingala.zip4j.model.LocalFileHeader
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.AesVersion
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.libprunus.crypto.zip.fixture.JulRefusalLog
import org.libprunus.crypto.zip.fixture.RawEntry
import org.libprunus.crypto.zip.fixture.RecordingOutputStream
import org.libprunus.crypto.zip.fixture.TrackingInputStream
import org.libprunus.crypto.zip.fixture.ZipRaw
import spock.lang.ResourceLock
import spock.lang.Specification
import spock.lang.TempDir

@ResourceLock("org.libprunus.crypto.zip")
class EncryptedZipWriterFormatIntegrationSpec extends Specification {
    private static final int NTFS_TIME_ID = 0x000a

    private static final int AES_VERSION_NEEDED = 51
    private static final int ZIP_CRYPTO_VERSION_NEEDED = 45
    private static final int LOCAL_FLAGS = 0x0809
    private static final byte[] ZIP64_EXTRA_BOTH_SIZES_ZERO = new byte[16]
    private static final byte[] AES_EXTRA_AE2_STRENGTH_256_DEFLATE = [2, 0, 0x41, 0x45, 3, 8, 0] as byte[]
    private static final int CENTRAL_SIGNATURE = 0x02014b50
    private static final int LOCAL_SIGNATURE = 0x04034b50
    private static final int CENTRAL_LOCAL_OFFSET = 42
    private static final int MAXIMUM_NAME_BYTES = 65_535
    private static final String OVERFLOWING_NAME = "é" * (MAXIMUM_NAME_BYTES.intdiv(2) + 1)
    private static final String FIRST_NAME = "first.txt"
    private static final String NEXT_NAME = "First.txt"
    private static final String C0_CONTROL_NAME = "record\t.txt"
    private static final String C1_CONTROL_NAME = "record\u0085.txt"
    private static final String SINGLE_DOT_NAME = "folder/./record.txt"
    private static final String DOUBLE_DOT_NAME = "folder/../record.txt"

    @TempDir
    Path directory

    private JulRefusalLog refusalLog

    def cleanup() {
        refusalLog?.close()
    }

    def "open with #label for #encryption refuses before using the target and emits one redacted debug event"() {
        given:
        def target = new RecordingOutputStream()
        def password = secret(value)
        refusalLog = new JulRefusalLog()

        when:
        ruleSelection == null ? EncryptedZipWriter.open(target, password, encryption) :
            EncryptedZipWriter.open(target, password, encryption, ruleSelection)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == reason
            target.size() == 0
            !target.closed
            password.length() == value.length()
            refusalLog.events() == [[Level.FINE, refusalMessage(rule, "open"), null]]
        }

        cleanup:
        password?.close()

        where:
        label                                      | encryption | value                          | ruleSelection             || reason                   | rule
        "an empty password and default rules"       | AES_256    | ""                             | null                      || EMPTY_PASSWORD_MESSAGE   | "nonempty-password"
        "an empty password and default rules"       | ZIP_CRYPTO | ""                             | null                      || EMPTY_PASSWORD_MESSAGE   | "nonempty-password"
        "an empty password and the nonempty rule"   | AES_256    | ""                             | Set.of(NONEMPTY_PASSWORD) || EMPTY_PASSWORD_MESSAGE   | "nonempty-password"
        "an empty password and the nonempty rule"   | ZIP_CRYPTO | ""                             | Set.of(NONEMPTY_PASSWORD) || EMPTY_PASSWORD_MESSAGE   | "nonempty-password"
        "a non-ASCII password and default rules"    | ZIP_CRYPTO | "café"                         | null                      || ASCII_PASSWORD_MESSAGE    | "zip-crypto-password-ascii"
        "an ill-formed password and default rules"  | AES_256    | "key" + UNPAIRED_HIGH_SURROGATE | null                      || PASSWORD_UNICODE_MESSAGE  | "aes-password-unicode"
        "a non-ASCII password and no optional rules"   | ZIP_CRYPTO | "café"                         | Set.of() || ASCII_PASSWORD_MESSAGE   | "zip-crypto-password-ascii"
        "an ill-formed password and no optional rules" | AES_256    | "key" + UNPAIRED_HIGH_SURROGATE | Set.of() || PASSWORD_UNICODE_MESSAGE | "aes-password-unicode"
    }

    def "add with #omittedRules omitted writes #label in #encryption and preserves local and central entry names in order"() {
        given:
        def target = new RecordingOutputStream()
        def password = secret(PASSWORD)
        def rules = EnumSet.allOf(ZipWriterRule)
        rules.removeAll(omittedRules)
        def writer = EncryptedZipWriter.open(target, password, encryption, rules)
        def names = [FIRST_NAME] + followingNames

        when:
        names.each { writer.add(it, MODIFIED, new ByteArrayInputStream(textContent())) }
        writer.close()

        then:
        def records = nameRecords(target.toByteArray())
        verifyAll {
            !records.isEmpty()
            records.size() == names.size()
            records == names.collect { [it, it] }
        }

        cleanup:
        writer?.close()
        password?.close()

        where:
        [encryption, omissionCase] << [ZipEncryption.values().toList(), [
            ["an exact duplicate", [FIRST_NAME], [UNIQUE_ENTRY_NAMES]],
            ["a C0 control character", [C0_CONTROL_NAME], [NO_CONTROL_CHARACTERS]],
            ["a C1 control character", [C1_CONTROL_NAME], [NO_CONTROL_CHARACTERS]],
            ["a single-dot segment", [SINGLE_DOT_NAME], [NO_DOT_SEGMENTS]],
            ["a double-dot segment", [DOUBLE_DOT_NAME], [NO_DOT_SEGMENTS]],
            ["all optional name cases together", [FIRST_NAME, C0_CONTROL_NAME, C1_CONTROL_NAME, SINGLE_DOT_NAME, DOUBLE_DOT_NAME], [UNIQUE_ENTRY_NAMES, NO_CONTROL_CHARACTERS, NO_DOT_SEGMENTS]],
            ["an ordinary name", ["record.txt"], []],
            ["a later colon", ["folder/x:y.txt", "ab:x"], []],
            ["a name without a drive or device letter", ["a", "@:x", "[:x", "`:x", "{:x", "é:x"], []]
        ]].combinations()
        label = omissionCase[0]
        followingNames = omissionCase[1]
        omittedRules = omissionCase[2]
    }

    def "add with #path rules refuses #label in #encryption before reading or writing and logs once"() {
        given:
        def target = new RecordingOutputStream()
        def password = secret(PASSWORD)
        def writer = ruleSelection == null ? EncryptedZipWriter.open(target, password, encryption) :
            EncryptedZipWriter.open(target, password, encryption, ruleSelection)
        writer.add(FIRST_NAME, MODIFIED, new ByteArrayInputStream(textContent()))
        def payload = textContent()
        def refusedContent = new TrackingInputStream(payload)
        int writtenBefore = target.size()
        refusalLog = new JulRefusalLog()

        when:
        writer.add(name, time, refusedContent)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == reason
            refusedContent.available() == payload.length
            !refusedContent.closed
            target.size() == writtenBefore
            refusalLog.events() == [[Level.FINE, refusalMessage(rule, "add"), null]]
        }

        cleanup:
        writer?.close()
        password?.close()

        where:
        [encryption, path, label, name, time, ruleSelection, reason, rule] << addRefusalScenarios()
    }

    def "add with #path rules still writes the next entry in #encryption after refusing #label"() {
        given:
        def target = new RecordingOutputStream()
        def password = secret(PASSWORD)
        def writer = ruleSelection == null ? EncryptedZipWriter.open(target, password, encryption) :
            EncryptedZipWriter.open(target, password, encryption, ruleSelection)
        def accepted = [(FIRST_NAME): textContent(), (NEXT_NAME): textContent()]
        writer.add(FIRST_NAME, MODIFIED, new ByteArrayInputStream(accepted[FIRST_NAME]))

        when:
        writer.add(name, time, new ByteArrayInputStream(textContent()))

        then:
        thrown(IllegalArgumentException)

        when:
        writer.add(NEXT_NAME, MODIFIED, new ByteArrayInputStream(accepted[NEXT_NAME]))
        writer.close()

        then:
        describe(readBack(directory, target.toByteArray(), PASSWORD)) == describe(accepted)

        cleanup:
        writer?.close()
        password?.close()

        where:
        [encryption, path, label, name, time, ruleSelection, _, _] << addRefusalScenarios()
    }

    private static List<List<Object>> addRefusalScenarios() {
        [ZipEncryption.values().toList(), [true, false], [
            ["an exact duplicate", FIRST_NAME, MODIFIED, UNIQUE_ENTRY_NAMES, NAME_DUPLICATE_MESSAGE, "unique-entry-names"],
            ["a C0 control character", C0_CONTROL_NAME, MODIFIED, NO_CONTROL_CHARACTERS, NAME_REFUSAL_PREFIX + "it contains a control character", "no-control-characters"],
            ["a C1 control character", C1_CONTROL_NAME, MODIFIED, NO_CONTROL_CHARACTERS, NAME_REFUSAL_PREFIX + "it contains a control character", "no-control-characters"],
            ["a single-dot segment", SINGLE_DOT_NAME, MODIFIED, NO_DOT_SEGMENTS, NAME_REFUSAL_PREFIX + "it has a dot segment", "no-dot-segments"],
            ["a double-dot segment", DOUBLE_DOT_NAME, MODIFIED, NO_DOT_SEGMENTS, NAME_REFUSAL_PREFIX + "it has a dot segment", "no-dot-segments"],
            ["an absolute name", "/record.txt", MODIFIED, null, NAME_REFUSAL_PREFIX + "it has an empty segment", "entry-name-empty-segment"],
            ["an interior empty segment", "folder//record.txt", MODIFIED, null, NAME_REFUSAL_PREFIX + "it has an empty segment", "entry-name-empty-segment"],
            ["a backslash", "folder\\record.txt", MODIFIED, null, NAME_REFUSAL_PREFIX + "it contains a backslash", "entry-name-backslash"],
            ["an unpaired surrogate", "record" + UNPAIRED_HIGH_SURROGATE, MODIFIED, null, NAME_UNICODE_MESSAGE, "entry-name-unicode"],
            ["a name wider than the UTF-8 field", OVERFLOWING_NAME, MODIFIED, null, NAME_REFUSAL_PREFIX + "it is longer than " + MAXIMUM_NAME_BYTES + " UTF-8 bytes", "entry-name-utf8-length"],
            ["a time below the DOS range", NEXT_NAME, LocalDateTime.of(1979, 12, 31, 23, 59, 58), null, TIME_MESSAGE, "dos-time"],
            ["a time above the DOS range", NEXT_NAME, LocalDateTime.of(2108, 1, 1, 0, 0), null, TIME_MESSAGE, "dos-time"]
        ] + ["C:x", "c:/x", "A:", "Z:x", "a:x", "z:x"].collect { name ->
            ["a drive or device letter (${name})", name, MODIFIED, null, NAME_REFUSAL_PREFIX + "it starts with a drive or device letter", "entry-name-drive-letter"]
        }].combinations().collect { encryption, useDefaultRules, refusalCase ->
            def (label, name, time, selectedRule, reason, rule) = refusalCase
            def ruleSelection = useDefaultRules ? null : selectedRule == null ? Set.of() : Set.of(selectedRule)
            [encryption, useDefaultRules ? "default" : "explicit", label, name, time, ruleSelection, reason, rule]
        }
    }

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
        AES_256    || 99     || [ZIP64_EXTRA_ID, AES_EXTRA_ID, NTFS_TIME_ID]
        ZIP_CRYPTO || 8      || [ZIP64_EXTRA_ID, NTFS_TIME_ID]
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
        AES_256    || [AES_EXTRA_ID, NTFS_TIME_ID]
        ZIP_CRYPTO || [NTFS_TIME_ID]
    }

    private static String derivedVerifier(byte[] salt) {
        def derived = pbkdf2(PASSWORD.toCharArray(), salt, AES_PBKDF2_ITERATIONS, AES_DERIVED_BYTES)
        hex(Arrays.copyOfRange(derived, AES_VERIFIER_OFFSET, AES_DERIVED_BYTES))
    }

    private static String refusalMessage(String rule, String operation) {
        "ZIP write refused: rule=${rule} operation=${operation}"
    }

    private static List<List<String>> nameRecords(byte[] archive) {
        def buffer = littleEndian(archive)
        int cursor = ZipRaw.centralDirectoryStart(archive)
        int previousLocal = -1
        (0..<classicEntryCount(archive)).collect {
            assert buffer.getInt(cursor) == CENTRAL_SIGNATURE
            int local = buffer.getInt(cursor + CENTRAL_LOCAL_OFFSET)
            assert local > previousLocal
            assert buffer.getInt(local) == LOCAL_SIGNATURE
            previousLocal = local
            int localLength = unsigned16(buffer, local + ZipRaw.LOCAL_FILE_NAME_LENGTH_OFFSET)
            int centralLength = unsigned16(buffer, cursor + ZipRaw.CENTRAL_NAME_LENGTH_OFFSET)
            def localName = new String(archive, local + LOCAL_HEADER_FIXED_SIZE, localLength, UTF_8)
            def centralName = new String(archive, cursor + ZipRaw.CENTRAL_HEADER_FIXED_SIZE, centralLength, UTF_8)
            cursor += ZipRaw.CENTRAL_HEADER_FIXED_SIZE + centralLength +
                    unsigned16(buffer, cursor + ZipRaw.CENTRAL_EXTRA_LENGTH_OFFSET) +
                    unsigned16(buffer, cursor + ZipRaw.CENTRAL_COMMENT_LENGTH_OFFSET)
            [localName, centralName]
        }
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
