package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.verifyArchive
import static org.libprunus.document.archive.fixture.NamingFixtures.batch

import java.nio.file.Path
import org.libprunus.document.archive.fixture.ArchiveTarget
import org.libprunus.document.archive.fixture.MeasuredInput
import spock.lang.Specification
import spock.lang.TempDir

class ZipArchivesInteropIntegrationSpec extends Specification {
    @TempDir
    Path directory

    def "round trips the exact names and equal size member bytes in both orders with plain AES and ZipCrypto protection"() {
        given:
        def names = ["資料.txt", "café.txt", "empty.bin"]
        def contents = [[0, 65, 66] as byte[], [67, 0, 68] as byte[], new byte[0]]
        names = reverse ? names.reverse() : names
        contents = reverse ? contents.reverse() : contents
        def nameBatch = batch(names.collect { "incoming/" + it })
        def password = PASSWORD_VALUE.toCharArray()
        def sources = contents.collect { new MeasuredInput(it) }
        def members = sources.withIndex().collect { source, index -> new ZipMember(contents[index].length, source) }
        def request = request(nameBatch, members, limits(3, 6), protection(mode, password))
        def output = new ArchiveTarget()

        when:
        def result = ZipArchives.write(request, output)

        then:
        result instanceof ZipResult.Written
        def headers = verifyArchive(file: directory.resolve("interop.zip"), archive: output.toByteArray(),
                passwordChars: password, mode: mode, names: names, contents: contents)
        headers*.lastModifiedTime == names.collect { DOS_TIMESTAMP }
        sources*.eofReads == [1, 1, 1]
        sources*.closes == [0, 0, 0]
        output.closes == 0

        cleanup:
        if (password != null) {
            Arrays.fill(password, (char) 0)
        }

        where:
        [mode, reverse] << [MODES, [false, true]].combinations()
    }
}
