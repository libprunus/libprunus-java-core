package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.verifyArchive
import static org.libprunus.document.archive.fixture.NamingFixtures.batch

import java.nio.file.Path
import org.libprunus.document.archive.fixture.ArchiveTarget
import spock.lang.Specification
import spock.lang.TempDir

class ZipLimitsSpec extends Specification {
    @TempDir
    Path directory

    def "writes both members when the archive meets the count and byte limits exactly"() {
        given:
        def nameBatch = batch(["b.txt", "a.txt"])
        def inputs = [source("same"), source("same")]
        def output = new ArchiveTarget()
        def request = request(nameBatch, inputs.collect { new ZipMember(4, it) }, limits(2, 8), new ZipProtection.None())

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Written(output.size())
            verifyArchive(file: directory.resolve("limits.zip"), archive: output.toByteArray(),
                    passwordChars: null, mode: null, names: ["b.txt", "a.txt"], contents: ["same".bytes, "same".bytes]).size() == 2
        }
    }

    def "refuses #reason when only that archive limit is exceeded"() {
        given:
        def nameBatch = batch(["b.txt", "a.txt"])
        def inputs = [source("same"), source("same")]
        def output = new ArchiveTarget()
        def request = request(nameBatch, inputs.collect { new ZipMember(4, it) },
                limits(memberLimit, byteLimit), new ZipProtection.None())

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Refused(reason)
            inputs*.attempts == [0, 0]
            output.size() == 0
        }

        where:
        memberLimit | byteLimit || reason
        1           | 8L        || ZipRefusal.MEMBER_LIMIT
        2           | 7L        || ZipRefusal.INPUT_LIMIT
    }

    def "retains explicit zero allowances independently and snapshots the builder"() {
        given:
        def builder = ZipLimits.builder().maximumMembers(0).maximumInputBytes(0)
        def zero = builder.build()

        when:
        def large = builder.maximumMembers(Integer.MAX_VALUE).maximumInputBytes(Long.MAX_VALUE).build()

        then:
        zero.maximumMembers() == 0
        zero.maximumInputBytes() == 0L
        large.maximumMembers() == Integer.MAX_VALUE
        large.maximumInputBytes() == Long.MAX_VALUE
    }

    def "requires an explicit nonnegative member count and byte count"() {
        given:
        def builder = ZipLimits.builder()
        if (memberLimit != null) {
            builder.maximumMembers(memberLimit)
        }
        if (byteLimit != null) {
            builder.maximumInputBytes(byteLimit)
        }

        when:
        builder.build()

        then:
        thrown(IllegalArgumentException)

        where:
        memberLimit | byteLimit
        null        | 0L
        0           | null
        -1          | 0L
        0           | -1L
    }
}
