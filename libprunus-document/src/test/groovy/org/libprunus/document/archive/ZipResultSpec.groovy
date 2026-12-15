package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.*
import static org.libprunus.document.archive.fixture.NamingFixtures.batch

import java.nio.file.Path
import org.libprunus.document.archive.fixture.ArchiveTarget
import spock.lang.Specification
import spock.lang.TempDir

class ZipResultSpec extends Specification {
    @TempDir
    Path directory

    def "returns Written for a complete readable archive"() {
        given:
        def output = new ArchiveTarget()
        def request = request(batch(["member.txt"]), [new ZipMember(1, source("x"))],
                limits(1, 1), new ZipProtection.None())

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Written(output.size())
            verifyArchive(file: directory.resolve("settled.zip"), archive: output.toByteArray(), passwordChars: null,
                    mode: null, names: ["member.txt"], contents: ["x".bytes]).size() == 1
        }
    }

    def "returns #expected without completing the archive"() {
        given:
        def output = new ArchiveTarget()
        def request = request(names: batch(["member.txt"]), members: [new ZipMember(size, source("x"))],
                limits: limits(1, size), protection: new ZipProtection.None(), cancelled: { cancelled })

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == expected
            !hasCentralDirectory(directory.resolve("incomplete.zip"), output.toByteArray())
        }

        where:
        size | cancelled || expected
        2L   | false     || new ZipResult.Refused(ZipRefusal.STREAM_LENGTH_MISMATCH)
        1L   | true      || new ZipResult.Cancelled()
    }
}
