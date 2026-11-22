package org.libprunus.crypto.zip

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.crypto.zip.ZipEncryption.AES_256
import static org.libprunus.crypto.zip.ZipEncryption.ZIP_CRYPTO
import static org.libprunus.crypto.zip.fixture.JdkOracles.sha256Hex
import static org.libprunus.crypto.zip.fixture.ZipArchives.*
import static org.libprunus.crypto.zip.fixture.ZipRaw.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.*

import groovy.json.JsonSlurper
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import org.libprunus.crypto.zip.fixture.RecordingOutputStream
import spock.lang.Requires
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

@Requires({ sys['libprunus.python'] && new File(sys['libprunus.python']).absoluteFile.parentFile?.parentFile?.directory })
class EncryptedZipWriterPythonInteropIntegrationSpec extends Specification {

    private static final Path SCRIPT = Path.of("src", "test", "python", "read_archive.py").toAbsolutePath()
    private static final int PROCESS_TIMEOUT_SECONDS = 60
    private static final int LARGE_PROCESS_TIMEOUT_SECONDS = 600
    private static final int LARGE_SPEC_TIMEOUT_MINUTES = 20
    private static final int LARGE_ENTRY_COUNT = 65_536
    private static final int TAMPER_OFFSET_IN_CIPHERTEXT = 1000
    private static final String TAMPERED_ENTRY = "random.bin"
    private static final String HMAC_REFUSAL_PREFIX = "Bad HMAC check for file"
    private static final List<LocalDateTime> ENTRY_TIMES = [
        LocalDateTime.of(2024, 5, 17, 9, 30, 12),
        LocalDateTime.of(2024, 5, 17, 9, 30, 13),
        LocalDateTime.of(1980, 1, 1, 0, 0, 0),
        LocalDateTime.of(2107, 12, 31, 23, 59, 59),
        LocalDateTime.of(2024, 2, 29, 23, 59, 58)
    ]

    @TempDir
    Path directory

    private static byte[] archiveWithTimes(
            ZipEncryption encryption, Map<String, byte[]> entries, List<LocalDateTime> times) {
        def target = new RecordingOutputStream()
        def password = secret(PASSWORD)
        try {
            def writer = EncryptedZipWriter.open(target, password, encryption)
            entries.eachWithIndex { name, content, index ->
                writer.add(name, times[index], new ByteArrayInputStream(content))
            }
            writer.close()
        } finally {
            password.close()
        }
        target.toByteArray()
    }

    private Map<String, Object> readWithPython(
            byte[] archive, String pythonEncryption, String password, int timeoutSeconds = PROCESS_TIMEOUT_SECONDS) {
        def file = directory.resolve("interop.zip")
        Files.write(file, archive)
        def process = new ProcessBuilder(
                System.getProperty("libprunus.python"), "-B", SCRIPT.toString(), file.toString(), pythonEncryption).start()
        try {
            def stdout = new ByteArrayOutputStream()
            def outputThread = process.consumeProcessOutputStream(stdout)
            process.consumeProcessErrorStream(new ByteArrayOutputStream())
            process.outputStream.withCloseable { it.write(password.getBytes(UTF_8)) }
            process.waitForOrKill(TimeUnit.SECONDS.toMillis(timeoutSeconds))
            outputThread.join()
            def text = stdout.toString(UTF_8)
            [exitCode: process.exitValue(), json: text.isBlank() ? [error: "NoOutput"] : new JsonSlurper().parseText(text)]
        } finally {
            process.destroyForcibly()
        }
    }

    def "python reads the #encryption entries with exact names, sizes, content digests and DOS times"() {
        given:
        def sample = sampleEntries()
        def expectedNames = sample.keySet().toList()
        def expectedLengths = sample.values()*.length
        def expectedDigests = sample.values().collect { sha256Hex(it) }
        def expectedDateTimes = ENTRY_TIMES.collect {
            [it.year, it.monthValue, it.dayOfMonth, it.hour, it.minute, it.second - it.second % 2]
        }

        when:
        def archive = archiveWithTimes(encryption, sample, ENTRY_TIMES)
        def result = readWithPython(archive, pythonEncryption, PASSWORD)

        then:
        def entries = result.json.entries
        def rawEntries = entriesOf(archive, headersOf(directory, archive))
        verifyAll {
            result.exitCode == 0
            entries*.name == expectedNames
            entries*.file_size == expectedLengths
            entries*.length == expectedLengths
            entries*.sha256 == expectedDigests
            entries*.date_time == expectedDateTimes
            entries*.compress_size == rawEntries*.dataLength
        }

        where:
        encryption | pythonEncryption
        AES_256    | "aes"
        ZIP_CRYPTO | "zip_crypto"
    }

    // A wrong ZipCrypto password passes the 1-byte check about once in 256 tries and then fails inside zlib.
    def "python refuses #encryption entries read with the wrong password as one of #refusalKinds"() {
        given:
        def entries = [(sampleEntries().keySet().first()): textContent()]

        when:
        def archive = archiveOf(encryption, PASSWORD, entries)
        def result = readWithPython(archive, pythonEncryption, WRONG_PASSWORD)

        then:
        verifyAll {
            result.exitCode != 0
            result.json.entries == null
            refusalKinds.contains(result.json.error)
        }

        where:
        encryption | pythonEncryption || refusalKinds
        AES_256    | "aes"            || ["RuntimeError"]
        ZIP_CRYPTO | "zip_crypto"     || ["RuntimeError", "BadZipFile", "error"]
    }

    def "python refuses an AES_256 archive whose ciphertext has one flipped byte by its HMAC check"() {
        given:
        def archive = archiveOf(AES_256, PASSWORD, sampleEntries())
        def tampered = entriesOf(archive, headersOf(directory, archive)).find { it.name == TAMPERED_ENTRY }
        def position = tampered.dataStart + AES_SALT_LENGTH + AES_VERIFIER_BYTES + TAMPER_OFFSET_IN_CIPHERTEXT
        archive[position] = (byte) (archive[position] ^ 0xFF)

        when:
        def result = readWithPython(archive, "aes", PASSWORD)

        then:
        verifyAll {
            result.exitCode != 0
            result.json.entries == null
            result.json.error == "BadZipFile"
            result.json.message.startsWith(HMAC_REFUSAL_PREFIX)
        }
    }

    @Timeout(value = LARGE_SPEC_TIMEOUT_MINUTES, unit = TimeUnit.MINUTES)
    def "python counts more than 65535 AES_256 entries and reads their names and content digests"() {
        given:
        def entries = new LinkedHashMap<String, byte[]>()
        (0..<LARGE_ENTRY_COUNT).each { entries[String.format("entry-%05d", it)] = it.toString().getBytes(UTF_8) }
        def expectedNameDigest = digestOf(entries.keySet())
        def expectedContentDigest = digestOf(entries.values().collect { sha256Hex(it) })

        when:
        def archive = archiveOf(AES_256, PASSWORD, entries)
        def result = readWithPython(archive, "aes", PASSWORD, LARGE_PROCESS_TIMEOUT_SECONDS)

        then:
        def pythonEntries = result.json.entries
        def actualNameDigest = digestOf(pythonEntries*.name)
        def actualContentDigest = digestOf(pythonEntries*.sha256)
        verifyAll {
            result.exitCode == 0
            pythonEntries.size() == LARGE_ENTRY_COUNT
            actualNameDigest == expectedNameDigest
            actualContentDigest == expectedContentDigest
        }
    }
}
