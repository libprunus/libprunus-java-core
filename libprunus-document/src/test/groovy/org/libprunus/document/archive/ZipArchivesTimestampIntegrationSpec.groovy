package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.directoryOffset
import static org.libprunus.document.archive.fixture.ArchiveReadback.verifyArchive

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.document.archive.fixture.ArchiveJvm
import org.libprunus.document.archive.fixture.ArchiveTimestampWriter
import spock.lang.Specification
import spock.lang.TempDir

class ZipArchivesTimestampIntegrationSpec extends Specification {
    private static final int LOCAL_TIMESTAMP_OFFSET = 10
    private static final int DIRECTORY_TIMESTAMP_OFFSET = 12

    @TempDir
    Path directory

    def "writes the same DOS timestamps across JVM time zones and locales for #protectionLabel"() {
        given:
        def password = PASSWORD_VALUE.toCharArray()

        when:
        byte[] western = writeArchive("Pacific/Honolulu", "en", "US", mode)
        byte[] eastern = writeArchive("Pacific/Kiritimati", "tr", "TR", mode)

        then:
        [western, eastern].each { byte[] archive ->
            assert verifyArchive(file: directory.resolve("verified.zip"), archive: archive, passwordChars: password,
                    mode: mode, names: ["one.txt"], contents: ["x".bytes]).size() == 1
            def fields = ByteBuffer.wrap(archive).order(ByteOrder.LITTLE_ENDIAN)
            assert fields.getInt(LOCAL_TIMESTAMP_OFFSET) == DOS_TIMESTAMP
            assert fields.getInt(directoryOffset(archive) + DIRECTORY_TIMESTAMP_OFFSET) == DOS_TIMESTAMP
        }
        mode != null || Arrays.equals(western, eastern)

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        mode << MODES
        protectionLabel = mode == null ? "plain ZIP" : mode.name()
    }

    private byte[] writeArchive(String zone, String language, String country, ZipEncryption mode) {
        def file = directory.resolve("${country}.zip")
        def exit = ArchiveJvm.run(directory, ["-Duser.timezone=${zone}".toString(), "-Duser.language=${language}".toString(),
            "-Duser.country=${country}".toString()], ArchiveTimestampWriter,
            [file.toString(), mode?.name() ?: "plain", zone, "${language}-${country}".toString()])
        assert exit == 0 : Files.readString(directory.resolve("output.txt"))
        Files.readAllBytes(file)
    }
}
