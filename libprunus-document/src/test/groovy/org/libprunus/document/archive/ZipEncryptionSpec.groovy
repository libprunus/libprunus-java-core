package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.verifyArchive
import static org.libprunus.document.archive.fixture.NamingFixtures.batch

import java.nio.file.Path
import org.libprunus.crypto.zip.ZipEncryption as CryptoZipEncryption
import org.libprunus.document.archive.fixture.ArchiveTarget
import spock.lang.Specification
import spock.lang.TempDir

class ZipEncryptionSpec extends Specification {
    @TempDir
    Path directory

    def "writes the requested plain or encrypted ZIP format"() {
        given:
        def password = PASSWORD_VALUE.toCharArray()
        def output = new ArchiveTarget()
        def request = request(batch(["member.bin"]), [new ZipMember(1, source("x"))],
                limits(1, 1), protection(mode, password))

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Written(output.size())
            verifyArchive(file: directory.resolve("method.zip"), archive: output.toByteArray(), passwordChars: password,
                    mode: mode, names: ["member.bin"], contents: ["x".bytes]).size() == 1
        }

        cleanup:
        if (password != null) {
            Arrays.fill(password, (char) 0)
        }

        where:
        mode << MODES
    }

    def "declares both encryption choices"() {
        expect:
        ZipEncryption.values()*.name() == ["AES_256", "ZIP_CRYPTO"]
    }

    def "declares the same encryption mode names as crypto-zip"() {
        expect:
        ZipEncryption.values()*.name().toSet() == CryptoZipEncryption.values()*.name().toSet()
    }
}
