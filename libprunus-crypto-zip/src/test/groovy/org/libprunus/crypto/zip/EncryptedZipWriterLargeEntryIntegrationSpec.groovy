package org.libprunus.crypto.zip

import static org.libprunus.crypto.zip.ZipEncryption.AES_256
import static org.libprunus.crypto.zip.fixture.ZipRaw.entriesOf
import static org.libprunus.crypto.zip.fixture.ZipTestValues.MODIFIED
import static org.libprunus.crypto.zip.fixture.ZipTestValues.PASSWORD

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.FileHeader
import org.libprunus.crypto.SecretText
import org.libprunus.crypto.zip.fixture.Tally
import org.libprunus.crypto.zip.fixture.ZeroInputStream
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

class EncryptedZipWriterLargeEntryIntegrationSpec extends Specification {

    private static final String ENTRY_NAME = "zeros.bin"
    private static final long BEYOND_FOUR_GIBIBYTES = (1L << 32) + 12_345L
    private static final int TIMEOUT_MINUTES = 20

    @TempDir
    Path directory

    @Timeout(value = TIMEOUT_MINUTES, unit = TimeUnit.MINUTES)
    def "add streams one AES_256 entry beyond 4 GiB of zeros that zip4j reads back with the exact size, checksum and data region"() {
        given:
        def archive = directory.resolve("large.zip")
        def expected = new Tally()
        new ZeroInputStream(BEYOND_FOUR_GIBIBYTES).transferTo(expected)
        def password = SecretText.adopt(PASSWORD.toCharArray())
        def output = new BufferedOutputStream(Files.newOutputStream(archive))
        def actual = new Tally()
        List<FileHeader> headers = []

        when: "the entry is streamed into the archive"
        def writer = EncryptedZipWriter.open(output, password, AES_256)
        writer.add(ENTRY_NAME, MODIFIED, new ZeroInputStream(BEYOND_FOUR_GIBIBYTES))
        writer.close()

        and: "zip4j streams the entry back out"
        new ZipFile(archive.toFile(), PASSWORD.toCharArray()).withCloseable { zipFile ->
            headers.addAll(zipFile.fileHeaders)
            zipFile.getInputStream(headers.first()).withCloseable { it.transferTo(actual) }
        }

        and: "the data region is measured in the raw archive"
        def dataRegion = entriesOf(Files.readAllBytes(archive), headers).first()

        then:
        headers.size() == 1
        verifyAll {
            headers.first().uncompressedSize == BEYOND_FOUR_GIBIBYTES
            headers.first().compressedSize == dataRegion.dataLength
            headers.first().compressedSize < BEYOND_FOUR_GIBIBYTES
            headers.first().crc == 0L
            dataRegion.descriptorCompressedSize == dataRegion.dataLength
            dataRegion.descriptorUncompressedSize == BEYOND_FOUR_GIBIBYTES
            actual.length == BEYOND_FOUR_GIBIBYTES
            actual.checksum == expected.checksum
        }

        cleanup:
        output?.close()
        password?.close()
    }
}
