package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.*
import static org.libprunus.document.archive.fixture.NamingFixtures.batch

import java.nio.file.Path
import org.libprunus.document.archive.fixture.ArchiveTarget
import spock.lang.Specification
import spock.lang.TempDir

class ArchiveWritingSpec extends Specification {
    @TempDir
    Path directory

    def "writes each exact member with the selected compression protection and finishes the central directory"() {
        given:
        def password = PASSWORD_VALUE.toCharArray()
        def nameBatch = batch(["last.txt", "first.txt"])
        def output = new ArchiveTarget()
        def request = request(nameBatch, [new ZipMember(2, source("ab")), new ZipMember(1, source("c"))],
                limits(2, 3), protection(mode, password))

        when:
        def result = ArchiveWriting.write(request, output)

        then:
        result instanceof ZipResult.Written
        def archive = output.toByteArray()
        verifyArchive(file: directory.resolve("complete.zip"), archive: archive, passwordChars: password, mode: mode,
                names: ["last.txt", "first.txt"], contents: ["ab".bytes, "c".bytes]).size() == 2
        directoryOffset(archive) > 0

        cleanup:
        if (password != null) {
            Arrays.fill(password, (char) 0)
        }

        where:
        mode << MODES
    }

}
