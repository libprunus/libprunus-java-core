package org.libprunus.document.archive

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.document.archive.ZipEncryption.*
import static org.libprunus.document.archive.ZipRefusal.*
import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.*
import static org.libprunus.document.archive.fixture.NamingFixtures.*

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import org.libprunus.document.archive.fixture.ArchiveTarget
import spock.lang.Specification
import spock.lang.TempDir

class ZipArchivesSpec extends Specification {
    private static final int NO_FAILURE = -1
    private static final String WRONG_PASSWORD_VALUE = PASSWORD_VALUE + "!"

    @TempDir
    Path directory

    def "writes a count-matched archive at its member and input limits"() {
        given:
        def nameBatch = batch(["b.txt", "a.txt"])
        def inputs = [source("x"), source("x")]
        def output = new ArchiveTarget()
        def password = PASSWORD_VALUE.toCharArray()
        def request = request(nameBatch, inputs.collect { new ZipMember(1, it) }, limits(2, 2), protection(mode, password))

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Written(output.size())
            verifyArchive(file: directory.resolve("checked.zip"), archive: output.toByteArray(), passwordChars: password,
                    mode: mode, names: ["b.txt", "a.txt"], contents: ["x".bytes, "x".bytes]).size() == 2
            inputs*.closes == [0, 0]
            output.closes == 0
        }

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        mode << MODES
    }

    def "refuses #reason for invalid counts sizes or passwords without reading or writing"() {
        given:
        def nameBatch = batch(["b.txt", "a.txt"])
        def inputs = sizes.collect { source("x") }
        def members = sizes.withIndex().collect { size, index -> new ZipMember(size, inputs[index]) }
        def output = new ArchiveTarget()
        def password = passwordValue.toCharArray()
        def request = request(nameBatch, members, limits(maximumMembers, maximumBytes), protection(mode, password))

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Refused(reason)
            inputs*.attempts.every { it == 0 }
            inputs*.closes.every { it == 0 }
            output.size() == 0
            output.closes == 0
        }

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        sizes                | maximumMembers | maximumBytes   | mode       | passwordValue                     || reason
        [1L]                 | 2              | 2L             | null       | PASSWORD_VALUE                  || MEMBER_BATCH_MISMATCH
        [1L]                 | 2              | 2L             | AES_256    | PASSWORD_VALUE                  || MEMBER_BATCH_MISMATCH
        [1L, 1L, 1L]         | 2              | 3L             | null       | PASSWORD_VALUE                  || MEMBER_BATCH_MISMATCH
        [1L, 1L]             | 1              | 2L             | null       | PASSWORD_VALUE                  || MEMBER_LIMIT
        [1L, 1L]             | 1              | 2L             | ZIP_CRYPTO | PASSWORD_VALUE                  || MEMBER_LIMIT
        [1L, -1L]            | 2              | 2L             | null       | PASSWORD_VALUE                  || INVALID_MEMBER_SIZE
        [-1L, 1L]            | 2              | 2L             | AES_256    | PASSWORD_VALUE                  || INVALID_MEMBER_SIZE
        [1L, 1L]             | 2              | 1L             | null       | PASSWORD_VALUE                  || INPUT_LIMIT
        [1L, 1L]             | 2              | 1L             | ZIP_CRYPTO | PASSWORD_VALUE                  || INPUT_LIMIT
        [Long.MAX_VALUE, 1L] | 2              | Long.MAX_VALUE | null       | PASSWORD_VALUE                  || INPUT_LIMIT
        [Long.MAX_VALUE, 1L] | 2              | Long.MAX_VALUE | AES_256    | PASSWORD_VALUE                  || INPUT_LIMIT
        [1L, 1L]             | 2              | 2L             | AES_256    | INVALID_AES_PASSWORD_VALUE      || INVALID_PASSWORD
        [1L, 1L]             | 2              | 2L             | ZIP_CRYPTO | INVALID_ZIP_CRYPTO_PASSWORD_VALUE || INVALID_PASSWORD
    }

    def "preflight returns #reason first when #conflict without reading or writing"() {
        given:
        def nameBatch = batch(["a.txt", "b.txt"].take(nameCount))
        def inputs = sizes.collect { source("x") }
        def members = sizes.withIndex().collect { size, index -> new ZipMember(size, inputs[index]) }
        def output = new ArchiveTarget()
        def request = request(nameBatch, members, limits(memberLimit, byteLimit), new ZipProtection.None())

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Refused(reason)
            inputs*.attempts.every { it == 0 }
            inputs*.closes.every { it == 0 }
            output.size() == 0
            output.closes == 0
        }

        where:
        conflict                          | nameCount | sizes     | memberLimit | byteLimit || reason
        "batch and member limit fail"     | 1         | [1L, 1L]  | 1           | 2L        || MEMBER_BATCH_MISMATCH
        "member limit and size fail"      | 2         | [-1L, 1L] | 1           | 2L        || MEMBER_LIMIT
        "member and byte limits fail"     | 2         | [1L, 1L]  | 1           | 1L        || MEMBER_LIMIT
        "size fails before byte limit"    | 2         | [-1L, 1L] | 2           | 0L        || INVALID_MEMBER_SIZE
        "byte limit fails before size"    | 2         | [1L, -1L] | 2           | 0L        || INPUT_LIMIT
    }

    def "cancels during preflight #scenario before reading or writing"() {
        given:
        def nameBatch = batch(["a.txt", "b.txt"].take(sizes.size()))
        def inputs = sizes.collect { source("x") }
        def members = sizes.withIndex().collect { size, index -> new ZipMember(size, inputs[index]) }
        def output = new ArchiveTarget()
        int checks = 0
        def request = request(names: nameBatch, members: members, limits: limits(2, 2), protection: new ZipProtection.None(),
                cancelled: { ++checks >= 3 })

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Cancelled()
            inputs*.attempts.every { it == 0 }
            inputs*.closes.every { it == 0 }
            output.size() == 0
            output.closes == 0
        }

        where:
        scenario                            | sizes
        "with an admissible member"         | [1L]
        "before a later size can refuse it" | [1L, -1L]
    }

    def "writes the batch members through the public ZIP entry in each protection mode"() {
        given:
        def nameBatch = batch(["folder/second.txt", "other/first.txt"])
        def inputs = [source("LEFT"), source("RITE")]
        def password = PASSWORD_VALUE.toCharArray()
        def wrong = WRONG_PASSWORD_VALUE.toCharArray()
        def output = new ArchiveTarget()
        def request = request(nameBatch, inputs.collect { new ZipMember(4, it) }, limits(2, 8), protection(mode, password))
        def file = directory.resolve("public.zip")

        when:
        def result = ZipArchives.write(request, output)

        then:
        result instanceof ZipResult.Written
        verifyArchive(file: file, archive: output.toByteArray(), passwordChars: password, mode: mode,
                names: ["second.txt", "first.txt"], contents: ["LEFT".bytes, "RITE".bytes]).size() == 2
        mode == null || rejectsPassword(file, wrong)
        inputs*.eofReads == [1, 1]
        inputs*.closes == [0, 0]
        output.closes == 0
        password == PASSWORD_VALUE.toCharArray()

        cleanup:
        if (password != null) {
            Arrays.fill(password, (char) 0)
        }
        if (wrong != null) {
            Arrays.fill(wrong, (char) 0)
        }

        where:
        mode << MODES
    }

    def "writes both distinct approved names in batch order"() {
        given:
        def nameBatch = batch(["a.txt", "b.txt"])
        def inputs = [source("a"), source("b")]
        def output = new ArchiveTarget()
        def request = request(nameBatch, inputs.collect { new ZipMember(1, it) }, limits(2, 2), new ZipProtection.None())

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Written(output.size())
            verifyArchive(file: directory.resolve("unique.zip"), archive: output.toByteArray(),
                    passwordChars: null, mode: null, names: ["a.txt", "b.txt"], contents: ["a".bytes, "b".bytes]).size() == 2
        }
    }

    def "writes an exactly measured member and confirms EOF in #mode"() {
        given:
        def input = source(content)
        input.blockSize = blockSize
        input.hesitate = hesitate
        def output = new ArchiveTarget()
        def password = PASSWORD_VALUE.toCharArray()
        def size = content.getBytes(UTF_8).length
        def request = request(batch(["one.txt"]), [new ZipMember(size, input)], limits(1, size), protection(mode, password))

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Written(output.size())
            verifyArchive(file: directory.resolve("length.zip"), archive: output.toByteArray(), passwordChars: password,
                    mode: mode, names: ["one.txt"], contents: [content.bytes]).size() == 1
            input.consumed == size
            input.eofReads == 1
            input.closes == 0
            output.closes == 0
        }

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        content | blockSize | hesitate
        ""      | 8         | false
        "abc"   | 8         | false
        "abc"   | 1         | true

        combined:
        mode << MODES
    }

    def "refuses a measured member length mismatch in #mode without completing the archive"() {
        given:
        def input = source(content)
        input.blockSize = 8
        def output = new ArchiveTarget()
        def password = PASSWORD_VALUE.toCharArray()
        def request = request(batch(["one.txt"]), [new ZipMember(3, input)], limits(1, 3), protection(mode, password))

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Refused(STREAM_LENGTH_MISMATCH)
            !hasCentralDirectory(directory.resolve("length.zip"), output.toByteArray())
            input.consumed == consumed
            input.eofReads == eofReads
            input.closes == 0
            output.closes == 0
        }

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        content || consumed | eofReads
        "ab"    || 2        | 1
        "abcd"  || 4        | 0
        "abcde" || 4        | 0

        combined:
        mode << MODES
    }

    def "propagates the original #failureAt IO failure with borrowed streams open"() {
        given:
        def input = source("abc")
        def output = new ArchiveTarget()
        def password = PASSWORD_VALUE.toCharArray()
        def nameBatch = batch(["one.txt"])
        def request = request(nameBatch, [new ZipMember(3, input)], limits(1, 3), protection(mode, password))
        input.failAt = inputFailureAt
        if (targetFailureAt != NO_FAILURE) {
            output.limit = targetFailureAt
        }
        def expectedFailure = inputFailureAt == NO_FAILURE ? output.failure : input.failure

        when:
        ZipArchives.write(request, output)

        then:
        def failure = thrown(IOException)
        verifyAll {
            failure.is(expectedFailure)
            input.consumed == expectedRead
            output.size() > 0
            !hasCentralDirectory(directory.resolve("failed.zip"), output.toByteArray())
            input.closes == 0
            output.closes == 0
        }

        cleanup:
        if (password != null) {
            Arrays.fill(password, (char) 0)
        }

        where:
        failureAt             | inputFailureAt | targetFailureAt || expectedRead
        "member block"        | 1              | NO_FAILURE      || 1
        "EOF probe"           | 3              | NO_FAILURE      || 3
        "after target prefix" | NO_FAILURE     | 5               || 0

        combined:
        mode << MODES
    }

    def "writes an empty plain archive within explicit zero limits"() {
        given:
        def nameBatch = batch([])
        def request = request(nameBatch, [], limits(0, 0), new ZipProtection.None())
        def output = new ArchiveTarget()
        def file = directory.resolve("empty.zip")

        when:
        def result = ZipArchives.write(request, output)
        Files.write(file, output.toByteArray())

        then:
        verifyAll {
            result == new ZipResult.Written(output.size())
            new ZipFile(file.toFile()).withCloseable { it.size() } == 0
            output.closes == 0
        }
    }
}
