package org.libprunus.crypto.zip

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.crypto.zip.ZipEncryption.AES_256
import static org.libprunus.crypto.zip.ZipEncryption.ZIP_CRYPTO
import static org.libprunus.crypto.zip.fixture.ZipArchives.*
import static org.libprunus.crypto.zip.fixture.ZipRaw.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.*

import java.nio.file.Path
import net.lingala.zip4j.exception.ZipException
import org.libprunus.crypto.SecretText
import org.libprunus.crypto.zip.fixture.HesitatingInputStream
import org.libprunus.crypto.zip.fixture.RecordingOutputStream
import org.libprunus.crypto.zip.fixture.TrackingInputStream
import spock.lang.Specification
import spock.lang.TempDir

class EncryptedZipWriterSpec extends Specification {

    @TempDir
    Path directory

    private final List<SecretText> ownedSecrets = []

    def cleanup() {
        ownedSecrets*.close()
    }

    private SecretText borrowed(String text) {
        def password = secret(text)
        ownedSecrets << password
        password
    }

    private EncryptedZipWriter writerTo(OutputStream target, ZipEncryption encryption = AES_256) {
        openWriter(target, encryption, ownedSecrets)
    }

    def "open writes nothing to the target before an entry is added or the writer is closed"() {
        given:
        def target = new RecordingOutputStream()

        when:
        writerTo(target, encryption)

        then:
        verifyAll {
            target.size() == 0
            !target.closed
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "open with #encryption refuses an empty password and writes nothing"() {
        given:
        def target = new RecordingOutputStream()

        when:
        EncryptedZipWriter.open(target, borrowed(""), encryption)

        then:
        def exception = thrown(IllegalArgumentException)
        verifyAll {
            exception.message == EMPTY_PASSWORD_MESSAGE
            target.size() == 0
            !target.closed
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "open with ZIP_CRYPTO refuses a #label password and writes nothing"() {
        given:
        def target = new RecordingOutputStream()

        when:
        EncryptedZipWriter.open(target, borrowed(password), ZIP_CRYPTO)

        then:
        def exception = thrown(IllegalArgumentException)
        verifyAll {
            exception.message == ASCII_PASSWORD_MESSAGE
            target.size() == 0
        }

        where:
        label                      || password
        "accented"                 || "café"
        "Chinese"                  || "密码"
        "emoji"                    || "pass😀"
        "first char above 0x7F"    || "pass" + (char) 0x80
        "unpaired surrogate"       || "ab" + UNPAIRED_HIGH_SURROGATE + "cd"
    }

    def "open with ZIP_CRYPTO accepts the highest ASCII character in the password and the entries read back"() {
        given:
        def passwordWithDelete = "pass" + (char) 0x7F + "word"
        def entries = [(sampleEntries().keySet().first()): textContent()]

        when:
        def archive = archiveOf(ZIP_CRYPTO, passwordWithDelete, entries)

        then:
        def actualSummary = describe(readBack(directory, archive, passwordWithDelete))
        def expectedSummary = describe(entries)
        verifyAll {
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }
    }

    def "open with AES_256 refuses a password with #label and writes nothing"() {
        given:
        def target = new RecordingOutputStream()

        when:
        EncryptedZipWriter.open(target, borrowed(password), AES_256)

        then:
        def exception = thrown(IllegalArgumentException)
        verifyAll {
            exception.message == PASSWORD_UNICODE_MESSAGE
            target.size() == 0
        }

        where:
        label                       || password
        "an unpaired high surrogate" || "ab" + UNPAIRED_HIGH_SURROGATE + "cd"
        "an unpaired low surrogate"  || "ab" + UNPAIRED_LOW_SURROGATE + "cd"
        "a reversed surrogate pair"  || "ab" + UNPAIRED_LOW_SURROGATE + UNPAIRED_HIGH_SURROGATE + "cd"
        "a trailing high surrogate"  || "abcd" + UNPAIRED_HIGH_SURROGATE
    }

    def "open with AES_256 accepts a password with a valid surrogate pair and the entries read back"() {
        given:
        def entries = [(sampleEntries().keySet().first()): textContent()]

        when:
        def archive = archiveOf(AES_256, PASSWORD_WITH_SURROGATE_PAIR, entries)

        then:
        def actualSummary = describe(readBack(directory, archive, PASSWORD_WITH_SURROGATE_PAIR))
        def expectedSummary = describe(entries)
        verifyAll {
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }
    }

    def "add round trips #encryption entries with exact names and contents including an empty one and a UTF-8 name"() {
        when:
        def archive = archiveOf(encryption, PASSWORD, sampleEntries())

        then:
        def actualSummary = describe(readBack(directory, archive, PASSWORD))
        def expectedSummary = describe(sampleEntries())
        verifyAll {
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "add round trips AES_256 entries under a password whose UTF-8 form is longer than the HMAC block"() {
        when:
        def archive = archiveOf(AES_256, PASSWORD_BEYOND_HMAC_BLOCK, sampleEntries())

        then:
        def actualSummary = describe(readBack(directory, archive, PASSWORD_BEYOND_HMAC_BLOCK))
        def expectedSummary = describe(sampleEntries())
        verifyAll {
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }
    }

    def "add produces #encryption entries a reader with the wrong password cannot read"() {
        given:
        def entries = [(sampleEntries().keySet().first()): textContent()]

        when:
        def archive = archiveOf(encryption, PASSWORD, entries)
        readBack(directory, archive, WRONG_PASSWORD)

        then:
        thrown(ZipException)

        where:
        encryption << ZipEncryption.values()
    }

    def "add refuses a name that exactly duplicates an earlier one for #encryption and writes nothing more"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)
        writer.add("same.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        def writtenBefore = target.size()

        when:
        writer.add("same.txt", MODIFIED, new ByteArrayInputStream("other".getBytes(UTF_8)))

        then:
        def exception = thrown(IllegalArgumentException)
        verifyAll {
            exception.message == NAME_DUPLICATE_MESSAGE
            target.size() == writtenBefore
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "add after a duplicate refusal for #encryption still accepts a distinct name and the first entry keeps its content"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)
        writer.add("same.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        def refusal = refuse(writer, "same.txt", MODIFIED)
        def other = "other".getBytes(UTF_8)
        def expected = ["same.txt": textContent(), "other.txt": other]

        when:
        writer.add("other.txt", MODIFIED, new ByteArrayInputStream(other))
        writer.close()

        then:
        def actualSummary = describe(readBack(directory, target.toByteArray(), PASSWORD))
        def expectedSummary = describe(expected)
        verifyAll {
            refusal?.message == NAME_DUPLICATE_MESSAGE
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "add accepts names that differ from an earlier one only in letter case"() {
        given:
        def entries = ["Report.txt": textContent(), "report.txt": "lower".getBytes(UTF_8)]

        when:
        def archive = archiveOf(AES_256, PASSWORD, entries)

        then:
        def actualSummary = describe(readBack(directory, archive, PASSWORD))
        def expectedSummary = describe(entries)
        verifyAll {
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }
    }

    def "add leaves the content stream open and reads it to its end"() {
        given:
        def content = new TrackingInputStream(textContent())
        def target = new RecordingOutputStream()
        def writer = writerTo(target)
        def expected = ["tracked.txt": textContent()]

        when:
        writer.add("tracked.txt", MODIFIED, content)
        writer.close()

        then:
        def actualSummary = describe(readBack(directory, target.toByteArray(), PASSWORD))
        def expectedSummary = describe(expected)
        verifyAll {
            !content.closed
            content.read() == -1
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }
    }

    def "add round trips #encryption content from a stream whose first read returns zero bytes"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)
        def expected = ["hesitant.txt": textContent()]

        when:
        writer.add("hesitant.txt", MODIFIED, new HesitatingInputStream(textContent()))
        writer.close()

        then:
        def actualSummary = describe(readBack(directory, target.toByteArray(), PASSWORD))
        def expectedSummary = describe(expected)
        verifyAll {
            expectedSummary.count > 0
            actualSummary == expectedSummary
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "add after close is refused as closed and writes nothing more"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)
        writer.add("first.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        writer.close()
        def writtenBefore = target.size()

        when:
        writer.add("late.txt", MODIFIED, new ByteArrayInputStream(textContent()))

        then:
        def exception = thrown(IllegalStateException)
        verifyAll {
            exception.message == CLOSED_MESSAGE
            target.size() == writtenBefore
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "close without entries writes only the classic end record, closes the target and yields a valid empty zip"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)

        when:
        writer.close()

        then:
        def archive = target.toByteArray()
        verifyAll {
            target.closed
            archive.length == CLASSIC_END_SIZE
            classicEntryCount(archive) == 0
            headersOf(directory, archive).isEmpty()
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "close writes the central directory and closes the target so every entry is listed"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target, encryption)
        writer.add("first.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        def writtenBefore = target.size()

        when:
        writer.close()

        then:
        verifyAll {
            target.closed
            target.size() > writtenBefore
            headersOf(directory, target.toByteArray())*.fileName == ["first.txt"]
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "close leaves the borrowed password open so it still yields its characters"() {
        given:
        def password = borrowed(PASSWORD)
        def writer = EncryptedZipWriter.open(new RecordingOutputStream(), password, encryption)
        writer.add("first.txt", MODIFIED, new ByteArrayInputStream(textContent()))

        when:
        writer.close()

        then:
        verifyAll {
            password.length() == PASSWORD.length()
            password.reveal { char[] characters -> new String(characters) } == PASSWORD
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "close twice throws nothing and appends nothing to the target"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target)
        writer.add("first.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        writer.close()
        def archiveBefore = target.toByteArray()

        when:
        writer.close()

        then:
        noExceptionThrown()
        summaryOf(target.toByteArray()) == summaryOf(archiveBefore)
    }
}
