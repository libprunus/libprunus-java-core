package org.libprunus.document.archive.fixture

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.NamingFixtures.batch

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.document.archive.ZipArchives
import org.libprunus.document.archive.ZipEncryption
import org.libprunus.document.archive.ZipMember
import org.libprunus.document.archive.ZipResult

final class ArchiveTimestampWriter {
    static void main(String[] arguments) {
        def output = Path.of(arguments[0])
        def mode = arguments[1] == "plain" ? null : ZipEncryption.valueOf(arguments[1])
        assert TimeZone.default.ID == arguments[2]
        assert Locale.default.toLanguageTag() == arguments[3]
        def password = PASSWORD_VALUE.toCharArray()
        def target = new ByteArrayOutputStream()
        try {
            def request = request(batch(["one.txt"]), [new ZipMember(1, source("x"))], limits(1, 1), protection(mode, password))
            assert ZipArchives.write(request, target) instanceof ZipResult.Written
            Files.write(output, target.toByteArray())
        } finally {
            Arrays.fill(password, (char) 0)
        }
    }
}
