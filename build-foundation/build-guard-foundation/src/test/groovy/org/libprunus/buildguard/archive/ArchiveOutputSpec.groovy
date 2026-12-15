package org.libprunus.buildguard.archive

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.gradle.testfixtures.ProjectBuilder
import spock.lang.Specification
import spock.lang.TempDir

class ArchiveOutputSpec extends Specification {

    @TempDir Path directory

    def "task output registrations share original bytes and distinguish a replacement at the same path"() {
        given:
        def project = ProjectBuilder.builder().withProjectDir(directory.toFile()).build()
        def owner = ArchiveFormatViews.owner(project).get()
        def file = directory.resolve('library.jar')
        write(file, 17)

        when:
        def first = owner.registerOutput(file, ':jar')
        def consumer = owner.registerOutput(file, ':verifyProvider')
        write(file, 18)
        def replacement = owner.registerOutput(file, ':verifyWhitelist')

        then:
        first.archive().is(consumer.archive())
        first.fingerprint() == consumer.fingerprint()
        first.role() != consumer.role()
        first.fingerprint() != replacement.fingerprint()
        first.archive().fileSize('classes').empty
        first.archive().fileSize('classes/binding').asLong == 1L
        first.archive().read('classes/binding', 1).get() == 17
        replacement.archive().read('classes/binding', 1).get() == 18

        cleanup:
        owner?.close()
    }

    private static void write(Path file, int value) {
        new ZipOutputStream(Files.newOutputStream(file)).withCloseable { zip ->
            zip.putNextEntry(new ZipEntry('classes/'))
            zip.closeEntry()
            zip.putNextEntry(new ZipEntry('classes/binding'))
            zip.write(value)
            zip.closeEntry()
        }
    }
}
