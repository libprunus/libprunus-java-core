package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.*
import static org.libprunus.document.archive.fixture.NamingFixtures.batch

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import org.libprunus.document.archive.fixture.ArchiveTarget
import spock.lang.Specification
import spock.lang.TempDir

class ZipArchivesCompletionIntegrationSpec extends Specification {
    @TempDir
    Path directory

    def "writes an empty protected archive within explicit zero limits"() {
        given:
        def password = PASSWORD_VALUE.toCharArray()
        def output = new ArchiveTarget()
        def request = request(batch([]), [], limits(0, 0), protection(mode, password))
        def file = directory.resolve("empty.zip")

        when:
        def result = ZipArchives.write(request, output)

        then:
        result instanceof ZipResult.Written
        Files.write(file, output.toByteArray())
        new ZipFile(file.toFile()).withCloseable { it.size() } == 0
        output.closes == 0

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        mode << ZipEncryption.values()
    }

    def "finishes the archive when cancellation arrives after the central directory starts"() {
        given:
        def names = ["member.txt"]
        byte[] bytes = "contents".bytes
        def nameBatch = batch(names)
        def password = PASSWORD_VALUE.toCharArray()
        def protection = protection(mode, password)
        def control = new ArchiveTarget()
        def caps = limits(1, bytes.length)
        assert ZipArchives.write(request(nameBatch, [new ZipMember(bytes.length, source("contents"))], caps, protection),
                control) instanceof ZipResult.Written
        int start = directoryOffset(control.toByteArray())
        def output = new ArchiveTarget()
        def member = source("contents")
        def active = request(names: nameBatch, members: [new ZipMember(bytes.length, member)], limits: caps,
                protection: protection, cancelled: { output.size() > start })

        when:
        def result = ZipArchives.write(active, output)

        then:
        result instanceof ZipResult.Written
        verifyArchive(file: directory.resolve("complete.zip"), archive: output.toByteArray(), passwordChars: password,
                mode: mode, names: names, contents: [bytes]).size() == 1
        output.size() > start
        member.eofReads == 1
        member.closes == 0
        output.closes == 0

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        mode << MODES
    }
}
