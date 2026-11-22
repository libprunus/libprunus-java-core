package org.libprunus.crypto.zip.fixture

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.crypto.zip.fixture.ZipTestValues.MODIFIED
import static org.libprunus.crypto.zip.fixture.ZipTestValues.PASSWORD
import static org.libprunus.crypto.zip.fixture.ZipTestValues.textContent

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.zip.CRC32
import java.util.zip.Deflater
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.FileHeader
import org.libprunus.crypto.SecretText
import org.libprunus.crypto.zip.EncryptedZipWriter
import org.libprunus.crypto.zip.ZipEncryption

final class ZipArchives {

    private static final int DOS_YEAR_SHIFT = 25
    private static final int DOS_YEAR_MASK = 0x7F
    private static final int DOS_YEAR_BASE = 1980
    private static final int DOS_MONTH_SHIFT = 21
    private static final int DOS_MONTH_MASK = 0xF
    private static final int DOS_DAY_SHIFT = 16
    private static final int DOS_DAY_MASK = 0x1F
    private static final int DOS_HOUR_SHIFT = 11
    private static final int DOS_HOUR_MASK = 0x1F
    private static final int DOS_MINUTE_SHIFT = 5
    private static final int DOS_MINUTE_MASK = 0x3F
    private static final int DOS_SECOND_MASK = 0x1F
    private static final int DOS_SECONDS_PER_UNIT = 2
    private static final int DEFLATE_SCRATCH_BYTES = 64
    private static final int NAME_SUMMARY_LIMIT = 64

    static SecretText secret(String text) {
        SecretText.adopt(text.toCharArray())
    }

    static EncryptedZipWriter openWriter(OutputStream target, ZipEncryption encryption, Collection<SecretText> owned) {
        def password = secret(PASSWORD)
        owned << password
        EncryptedZipWriter.open(target, password, encryption)
    }

    static byte[] archiveOf(
            ZipEncryption encryption, String passwordText, Map<String, byte[]> entries, LocalDateTime modified = MODIFIED) {
        def target = new RecordingOutputStream()
        def password = secret(passwordText)
        try {
            def writer = EncryptedZipWriter.open(target, password, encryption)
            entries.each { name, content -> writer.add(name, modified, new ByteArrayInputStream(content)) }
            writer.close()
        } finally {
            password.close()
        }
        target.toByteArray()
    }

    static Map<String, byte[]> readBack(Path directory, byte[] archive, String password, Collection<String> only = null) {
        def file = directory.resolve("archive.zip")
        Files.write(file, archive)
        def contents = new LinkedHashMap<String, byte[]>()
        new ZipFile(file.toFile(), password.toCharArray()).withCloseable { zipFile ->
            zipFile.fileHeaders.each { header ->
                if (only == null || only.contains(header.fileName)) {
                    contents[header.fileName] = zipFile.getInputStream(header).withCloseable { it.readAllBytes() }
                }
            }
        }
        contents
    }

    static List<FileHeader> headersOf(Path directory, byte[] archive) {
        def file = directory.resolve("archive.zip")
        Files.write(file, archive)
        new ZipFile(file.toFile()).withCloseable { zipFile -> new ArrayList<FileHeader>(zipFile.fileHeaders) }
    }

    static Map<String, Object> describe(Map<String, byte[]> entries) {
        [count: entries.size(), entries: entries.collect { name, content -> "${summaryOfName(name)} ${summaryOf(content)}".toString() }]
    }

    static String summaryOfName(String name) {
        name.length() > NAME_SUMMARY_LIMIT ? "${name.length()} chars sha256 ${digestOf([name])}".toString() : name
    }

    static String summaryOf(byte[] content) {
        "${content.length} bytes crc ${crcOf(content)}"
    }

    static long crcOf(byte[] content) {
        def checksum = new CRC32()
        checksum.update(content)
        checksum.value
    }

    static String digestOf(Collection<String> names) {
        MessageDigest.getInstance("SHA-256").digest(names.join("\n").getBytes(UTF_8)).encodeHex().toString()
    }

    static LocalDateTime storedTime(FileHeader header) {
        long dos = header.lastModifiedTime
        LocalDateTime.of(
                (int) (((dos >> DOS_YEAR_SHIFT) & DOS_YEAR_MASK) + DOS_YEAR_BASE),
                (int) ((dos >> DOS_MONTH_SHIFT) & DOS_MONTH_MASK),
                (int) ((dos >> DOS_DAY_SHIFT) & DOS_DAY_MASK),
                (int) ((dos >> DOS_HOUR_SHIFT) & DOS_HOUR_MASK),
                (int) ((dos >> DOS_MINUTE_SHIFT) & DOS_MINUTE_MASK),
                (int) ((dos & DOS_SECOND_MASK) * DOS_SECONDS_PER_UNIT))
    }

    static int emptyDeflateLength() {
        def deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true)
        try {
            deflater.finish()
            deflater.deflate(new byte[DEFLATE_SCRATCH_BYTES])
        } finally {
            deflater.end()
        }
    }

    static IllegalArgumentException refuse(EncryptedZipWriter writer, String name, LocalDateTime modified) {
        try {
            writer.add(name, modified, new ByteArrayInputStream(textContent()))
        } catch (IllegalArgumentException caught) {
            return caught
        }
        null
    }

    static Throwable failAdd(EncryptedZipWriter writer, InputStream content) {
        try {
            writer.add("broken.bin", MODIFIED, content)
        } catch (Throwable caught) {
            return caught
        }
        null
    }
}
