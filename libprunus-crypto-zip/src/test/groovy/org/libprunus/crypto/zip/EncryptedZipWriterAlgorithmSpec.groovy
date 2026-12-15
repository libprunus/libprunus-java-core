package org.libprunus.crypto.zip

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.crypto.zip.ZipEncryption.AES_256
import static org.libprunus.crypto.zip.ZipEncryption.ZIP_CRYPTO
import static org.libprunus.crypto.zip.fixture.ZipArchives.*
import static org.libprunus.crypto.zip.fixture.ZipRaw.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.*

import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import net.lingala.zip4j.ZipFile
import org.apache.commons.compress.archivers.zip.ZipFile as CentralDirectoryZipFile
import org.libprunus.crypto.SecretText
import org.libprunus.crypto.zip.fixture.RecordingOutputStream
import org.libprunus.crypto.zip.fixture.TrackingInputStream
import org.libprunus.crypto.zip.fixture.ZipCountNames
import spock.lang.Specification
import spock.lang.TempDir

class EncryptedZipWriterAlgorithmSpec extends Specification {

    private static final int NAME_BYTE_LIMIT = 65_535
    private static final int ZIP4J_NAME_BYTE_LIMIT = 4_096
    private static final int TWO_BYTE_CHARS_WITHIN_LIMIT = NAME_BYTE_LIMIT.intdiv(2)
    private static final String MIXED_WIDTH_SUFFIX = "é€😀"
    private static final String MIXED_WIDTH_NAME_AT_LIMIT =
            "a" * (NAME_BYTE_LIMIT - MIXED_WIDTH_SUFFIX.getBytes(UTF_8).length) + MIXED_WIDTH_SUFFIX
    private static final int LARGEST_CLASSIC_ENTRY_COUNT = 65_534
    private static final LocalDateTime FIRST_DOS_TIME = LocalDateTime.of(1980, 1, 1, 0, 0, 0)
    private static final LocalDateTime LAST_DOS_TIME = LocalDateTime.of(2107, 12, 31, 23, 59, 59)

    private static final String CONTROL_REASON = "it contains a control character"
    private static final String BACKSLASH_REASON = "it contains a backslash"
    private static final String EMPTY_SEGMENT_REASON = "it has an empty segment"
    private static final String DOT_SEGMENT_REASON = "it has a dot segment"
    private static final String TOO_LONG_REASON = "it is longer than " + NAME_BYTE_LIMIT + " UTF-8 bytes"

    private static final Map<String, List<String>> REFUSED_NAMES = [
        "empty"                          : ["", EMPTY_SEGMENT_REASON],
        "absolute"                       : ["/report.txt", EMPTY_SEGMENT_REASON],
        "backslash"                      : ["folder\\report.txt", BACKSLASH_REASON],
        "empty segment"                  : ["folder//report.txt", EMPTY_SEGMENT_REASON],
        "trailing slash"                 : ["folder/", EMPTY_SEGMENT_REASON],
        "single dot segment"             : ["folder/./report.txt", DOT_SEGMENT_REASON],
        "leading single dot segment"     : ["./report.txt", DOT_SEGMENT_REASON],
        "double dot segment"             : ["folder/../report.txt", DOT_SEGMENT_REASON],
        "lone single dot"                : [".", DOT_SEGMENT_REASON],
        "lone double dot"                : ["..", DOT_SEGMENT_REASON],
        "tab"                            : ["report\t.txt", CONTROL_REASON],
        "line feed"                      : ["report\n.txt", CONTROL_REASON],
        "highest control character"      : ["report" + (char) 0x1F + ".txt", CONTROL_REASON],
        "null character"                 : ["report" + (char) 0 + ".txt", CONTROL_REASON],
        "delete character"               : ["report" + (char) 0x7F + ".txt", CONTROL_REASON],
        "lowest C1 control character"    : ["report" + (char) 0x80 + ".txt", CONTROL_REASON],
        "highest C1 control character"   : ["report" + (char) 0x9F + ".txt", CONTROL_REASON],
        "unpaired high surrogate"        : ["report" + UNPAIRED_HIGH_SURROGATE + ".txt", UNICODE_REASON],
        "unpaired low surrogate"         : ["report" + UNPAIRED_LOW_SURROGATE + ".txt", UNICODE_REASON],
        "one ASCII byte over the limit"  : ["a" * (NAME_BYTE_LIMIT + 1), TOO_LONG_REASON],
        "one 2-byte char over the limit" : ["é" * (TWO_BYTE_CHARS_WITHIN_LIMIT + 1), TOO_LONG_REASON],
        "one mixed-width byte over the limit": ["a" + MIXED_WIDTH_NAME_AT_LIMIT, TOO_LONG_REASON]
    ]

    private static final Map<String, String> UNICODE_NAMES = [
        "an unpaired high surrogate" : "report" + UNPAIRED_HIGH_SURROGATE + ".txt",
        "an unpaired low surrogate"  : "report" + UNPAIRED_LOW_SURROGATE + ".txt",
        "a reversed surrogate pair"  : "report" + UNPAIRED_LOW_SURROGATE + UNPAIRED_HIGH_SURROGATE + ".txt",
        "a trailing high surrogate"  : "report" + UNPAIRED_HIGH_SURROGATE
    ]

    @TempDir
    Path directory

    private final List<SecretText> ownedSecrets = []

    def cleanup() {
        ownedSecrets*.close()
    }

    private EncryptedZipWriter writerTo(OutputStream target, ZipEncryption encryption = AES_256) {
        openWriter(target, encryption, ownedSecrets)
    }

    def "open with ZIP_CRYPTO refuses a #label password and writes nothing"() {
        given:
        def target = new RecordingOutputStream()
        def borrowedPassword = secret(password)
        ownedSecrets << borrowedPassword

        when:
        EncryptedZipWriter.open(target, borrowedPassword, ZIP_CRYPTO)

        then:
        def exception = thrown(EncryptedZipWriter.Refused)
        verifyAll {
            exception.message == ASCII_PASSWORD_MESSAGE
            exception.isAboutPassword()
            target.size() == 0
            !target.closed
        }

        where:
        label                      || password
        "accented"                 || "café"
        "Chinese"                  || "密码"
        "emoji"                    || "pass😀"
        "first char above 0x7F"    || "pass" + (char) 0x80
        "unpaired surrogate"       || "ab" + UNPAIRED_HIGH_SURROGATE + "cd"
    }

    def "add refuses a name that is #label for #encryption and writes nothing"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)
        byte[] payload = textContent()
        def content = new TrackingInputStream(payload)

        when:
        writer.add(name, MODIFIED, content)

        then:
        def exception = thrown(EncryptedZipWriter.Refused)
        verifyAll {
            exception.message == message
            !exception.isAboutPassword()
            content.available() == payload.length
            !content.closed
            target.size() == 0
            !target.closed
        }

        cleanup:
        writer?.abort()

        where:
        [encryption, refusedName] << [ZipEncryption.values().toList(), REFUSED_NAMES.entrySet().toList()].combinations()
        label = refusedName.key
        name = refusedName.value[0]
        message = NAME_REFUSAL_PREFIX + refusedName.value[1]
    }

    def "add after a refusal of a name that is #label for #encryption still accepts a valid entry and the archive holds only that entry"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)
        def refusal = refuse(writer, name, MODIFIED)
        def expected = ["valid.txt": textContent()]

        when:
        writer.add("valid.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        writer.close()

        then:
        def actualSummary = describe(readBack(directory, target.toByteArray(), PASSWORD))
        def expectedSummary = describe(expected)
        verifyAll {
            refusal?.message == message
            expectedSummary.count > 0
            actualSummary.count == expectedSummary.count
            actualSummary == expectedSummary
        }

        cleanup:
        writer?.abort()

        where:
        [encryption, refusedName] << [ZipEncryption.values().toList(), REFUSED_NAMES.entrySet().toList()].combinations()
        label = refusedName.key
        name = refusedName.value[0]
        message = NAME_REFUSAL_PREFIX + refusedName.value[1]
    }

    def "add refuses a name with #label for #encryption with the well-formed Unicode reason and writes nothing"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)
        byte[] payload = textContent()
        def content = new TrackingInputStream(payload)

        when:
        writer.add(name, MODIFIED, content)

        then:
        def exception = thrown(EncryptedZipWriter.Refused)
        verifyAll {
            exception.message == NAME_UNICODE_MESSAGE
            !exception.isAboutPassword()
            content.available() == payload.length
            !content.closed
            target.size() == 0
            !target.closed
        }

        cleanup:
        writer?.abort()

        where:
        [encryption, unicodeName] << [ZipEncryption.values().toList(), UNICODE_NAMES.entrySet().toList()].combinations()
        label = unicodeName.key
        name = unicodeName.value
    }

    def "add accepts a #label name that only resembles a refused shape and reads it back exactly"() {
        given:
        def entries = [(name): textContent()]

        when:
        def archive = archiveOf(AES_256, PASSWORD, entries)

        then:
        def expectedSummary = describe(entries)
        byte[] encodedName = name.getBytes(UTF_8)
        if (encodedName.length > ZIP4J_NAME_BYTE_LIMIT) {
            def actual = CentralDirectoryZipFile.builder().setByteArray(archive).setIgnoreLocalFileHeader(true).get().withCloseable { zip ->
                def records = Collections.list(zip.getEntries())
                [count: records.size(),
                 exactName: records.every { Arrays.equals(it.getRawName(), encodedName) },
                 encrypted: records.every { it.getGeneralPurposeBit().usesEncryption() }]
            }
            verifyAll {
                expectedSummary.count > 0
                actual.count == expectedSummary.count
                actual.exactName
                actual.encrypted
            }
        } else {
            def actualSummary = describe(readBack(directory, archive, PASSWORD))
            verifyAll {
                expectedSummary.count > 0
                actualSummary.count == expectedSummary.count
                actualSummary == expectedSummary
            }
        }

        where:
        label                              || name
        "leading dot"                      || ".hidden"
        "leading double dot"               || "..data"
        "embedded double dot"              || "a..b/c"
        "triple dot"                       || "..."
        "dotted directory"                 || "folder.d/.file"
        "dot-prefixed segment"             || "folder/.x"
        "dot-prefixed hidden segment"      || "folder/.hidden"
        "spaced"                           || "with space/a b.txt"
        "lowest printable"                 || "a" + (char) 0x20 + "b"
        "highest printable ASCII"          || "a" + (char) 0x7E + "b"
        "first character above the C1"     || "a" + (char) 0xA0 + "b"
        "valid surrogate pair"             || "😀/記録.txt"
        "ASCII bytes at the limit"         || "a" * NAME_BYTE_LIMIT
        "2-byte chars filling the limit"   || "é" * TWO_BYTE_CHARS_WITHIN_LIMIT + "a"
        "mixed-width bytes at the limit"   || MIXED_WIDTH_NAME_AT_LIMIT
    }

    def "add refuses the time #modified as outside the DOS range for #encryption and writes nothing"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)

        when:
        writer.add("timed.txt", modified, new ByteArrayInputStream(textContent()))

        then:
        def exception = thrown(IllegalArgumentException)
        verifyAll {
            exception.message == TIME_MESSAGE
            target.size() == 0
            !target.closed
        }

        where:
        [encryption, modified] << [
            ZipEncryption.values().toList(),
            [FIRST_DOS_TIME.minusSeconds(1), FIRST_DOS_TIME.minusNanos(1), LAST_DOS_TIME.plusSeconds(1)]
        ].combinations()
    }

    def "add after a refusal of the time #modified for #encryption still accepts a valid entry and the archive holds only that entry"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)
        def refusal = refuse(writer, "timed.txt", modified)
        def expected = ["valid.txt": textContent()]

        when:
        writer.add("valid.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        writer.close()

        then:
        def actualSummary = describe(readBack(directory, target.toByteArray(), PASSWORD))
        def expectedSummary = describe(expected)
        verifyAll {
            refusal?.message == TIME_MESSAGE
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }

        where:
        [encryption, modified] << [
            ZipEncryption.values().toList(),
            [FIRST_DOS_TIME.minusSeconds(1), LAST_DOS_TIME.plusSeconds(1)]
        ].combinations()
    }

    def "add stores the time #modified of a #encryption entry as #stored at two-second resolution rounded down"() {
        when:
        def headers = headersOf(directory, archiveOf(encryption, PASSWORD, ["timed.txt": textContent()], modified))

        then:
        headers.size() == 1
        storedTime(headers[0]) == stored

        where:
        encryption | modified                                      || stored
        AES_256    | FIRST_DOS_TIME                                || FIRST_DOS_TIME
        AES_256    | FIRST_DOS_TIME.plusSeconds(1)                 || FIRST_DOS_TIME
        AES_256    | LocalDateTime.of(2024, 2, 29, 12, 34, 56)     || LocalDateTime.of(2024, 2, 29, 12, 34, 56)
        AES_256    | LocalDateTime.of(2024, 2, 29, 12, 34, 57)     || LocalDateTime.of(2024, 2, 29, 12, 34, 56)
        AES_256    | LocalDateTime.of(2024, 2, 29, 12, 34, 56, 999_999_999) || LocalDateTime.of(2024, 2, 29, 12, 34, 56)
        AES_256    | LAST_DOS_TIME.minusSeconds(1)                 || LAST_DOS_TIME.minusSeconds(1)
        AES_256    | LAST_DOS_TIME                                 || LAST_DOS_TIME.minusSeconds(1)
        ZIP_CRYPTO | LocalDateTime.of(2024, 2, 29, 12, 34, 56)     || LocalDateTime.of(2024, 2, 29, 12, 34, 56)
        ZIP_CRYPTO | LocalDateTime.of(2024, 2, 29, 12, 34, 57)     || LocalDateTime.of(2024, 2, 29, 12, 34, 56)
    }

    def "add writes #entryCount ZIP_CRYPTO entries that zip4j counts and reads back, with the ZIP64 end records present only above the classic count limit"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, ZIP_CRYPTO)
        def names = ZipCountNames.NAMES.subList(0, entryCount)
        def sampled = [names.first(), names[entryCount.intdiv(2)], names.last()]
        def expectedSample = new LinkedHashMap<String, byte[]>()
        sampled.each { expectedSample[it] = it.getBytes(UTF_8) }
        def expectedDigest = digestOf(names)
        def expectedSampleSummary = describe(expectedSample)
        def expectedClassicCount = zip64 ? ALL_ONES_ENTRY_COUNT : entryCount

        when:
        names.each { writer.add(it, MODIFIED, new ByteArrayInputStream(it.getBytes(UTF_8))) }
        writer.close()

        then:
        def archive = target.toByteArray()
        def file = Files.write(directory.resolve("archive.zip"), archive)
        def actual = new ZipFile(file.toFile(), PASSWORD.toCharArray()).withCloseable { zip ->
            def headers = zip.fileHeaders
            def entries = new LinkedHashMap<String, byte[]>()
            headers.each { header ->
                if (sampled.contains(header.fileName)) {
                    entries[header.fileName] = zip.getInputStream(header).withCloseable { it.readAllBytes() }
                }
            }
            [count: headers.size(), namesDigest: digestOf(headers*.fileName), sample: describe(entries)]
        }
        verifyAll {
            actual.count == names.size()
            actual.namesDigest == expectedDigest
            hasZip64Locator(archive) == zip64
            classicEntryCount(archive) == expectedClassicCount
            actual.sample == expectedSampleSummary
        }

        where:
        entryCount                         || zip64
        LARGEST_CLASSIC_ENTRY_COUNT        || false
        LARGEST_CLASSIC_ENTRY_COUNT + 1    || true
        LARGEST_CLASSIC_ENTRY_COUNT + 2    || true
    }
}
