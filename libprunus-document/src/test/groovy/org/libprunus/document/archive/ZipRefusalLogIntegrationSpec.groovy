package org.libprunus.document.archive

import static ch.qos.logback.classic.Level.DEBUG
import static org.libprunus.document.archive.ZipRefusal.*
import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.hasCentralDirectory
import static org.libprunus.document.archive.fixture.NamingFixtures.*

import java.nio.file.Path
import java.util.logging.Level
import org.libprunus.document.archive.fixture.ArchiveRefusalLog
import org.libprunus.document.archive.fixture.ArchiveTarget
import org.libprunus.document.archive.fixture.ZipWriterRefusalLog
import spock.lang.Specification
import spock.lang.TempDir

class ZipRefusalLogIntegrationSpec extends Specification {
    @TempDir
    Path directory

    def "logs only the rule and stage when a limit needed for naming is negative"() {
        given:
        def log = new ArchiveRefusalLog()

        when:
        budget(maximumMembers, maximumCandidates)

        then:
        thrown(IllegalArgumentException)
        log.events() == [[DEBUG, message, null]]

        cleanup:
        log?.close()

        where:
        maximumMembers | maximumCandidates || message
        -1           | 0                 || "ZIP refused: rule=MEMBER_LIMIT stage=CONFIGURE"
        0            | -1                || "ZIP refused: rule=NAME_WORK_LIMIT stage=CONFIGURE"
    }

    def "logs only the rule and stage when a ZIP allowance is negative or missing"() {
        given:
        def builder = ZipLimits.builder()
        if (maximumMembers != null) {
            builder.maximumMembers(maximumMembers)
        }
        if (maximumInputBytes != null) {
            builder.maximumInputBytes(maximumInputBytes)
        }
        def log = new ArchiveRefusalLog()

        when:
        builder.build()

        then:
        thrown(IllegalArgumentException)
        log.events() == [[DEBUG, message, null]]

        cleanup:
        log?.close()

        where:
        maximumMembers | maximumInputBytes || message
        null           | 0L                || "ZIP refused: rule=MEMBER_LIMIT stage=CONFIGURE"
        -1             | 0L                || "ZIP refused: rule=MEMBER_LIMIT stage=CONFIGURE"
        0              | null              || "ZIP refused: rule=INPUT_LIMIT stage=CONFIGURE"
        0              | -1L               || "ZIP refused: rule=INPUT_LIMIT stage=CONFIGURE"
    }

    def "logs only the rule and stage for a refused ordinary name batch"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name ->
            compared << name
            comparisonKey == null ? Optional.empty() : Optional.of(comparisonKey)
        }
        def log = new ArchiveRefusalLog()

        when:
        def result = ArchiveNames.regular(names, comparison, budget(maximumMembers, maximumCandidates))

        then:
        result == new ArchiveNaming.Refused(reason)
        compared == expectedComparisons
        log.events() == [[DEBUG, message, null]]

        cleanup:
        log?.close()

        where:
        names                       | maximumMembers | maximumCandidates | comparisonKey || expectedComparisons    | reason                     | message
        ["private/.."]              | 1            | 1                 | "key"         || []                     | INVALID_NAME               | "ZIP refused: rule=INVALID_NAME stage=NAMING"
        ["private-a", "private-b"]  | 2            | 2                 | ""            || names                  | DUPLICATE_NAME             | "ZIP refused: rule=DUPLICATE_NAME stage=NAMING"
        ["private-a"]               | 1            | 1                 | null          || names                  | NAME_COMPARISON_UNPROVABLE | "ZIP refused: rule=NAME_COMPARISON_UNPROVABLE stage=NAMING"
        ["private-a"]               | 1            | 0                 | "key"         || []                     | NAME_WORK_LIMIT            | "ZIP refused: rule=NAME_WORK_LIMIT stage=NAMING"
        ["private-a"]               | 0            | 1                 | "key"         || []                     | MEMBER_LIMIT               | "ZIP refused: rule=MEMBER_LIMIT stage=NAMING"
    }

    def "logs only the rule and stage when a registered export suffix is invalid"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }
        def log = new ArchiveRefusalLog()

        when:
        def result = ArchiveNames.export([exportName("private", ".tar.gz")], comparison, budget(1, 1))

        then:
        result == new ArchiveNaming.Refused(INVALID_NAME)
        compared.isEmpty()
        log.events() == [[DEBUG, "ZIP refused: rule=INVALID_NAME stage=NAMING", null]]

        cleanup:
        log?.close()
    }

    def "logs a comparison refusal when the authority changes the key for an already seen candidate"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name ->
            compared << name
            Optional.of(compared.size() == 1 ? "first-key" : "changed-key")
        }
        def log = new ArchiveRefusalLog()

        when:
        def result = ArchiveNames.export([exportName("private"), exportName("private")], comparison, budget(2, 3))

        then:
        result == new ArchiveNaming.Refused(NAME_COMPARISON_UNPROVABLE)
        compared == ["private.txt", "private.txt"]
        log.events() == [[DEBUG, "ZIP refused: rule=NAME_COMPARISON_UNPROVABLE stage=NAMING", null]]

        cleanup:
        log?.close()
    }

    def "logs only the rule and stage for a preflight refusal before reading any member"() {
        given:
        def input = source("private")
        def output = new ArchiveTarget()
        def nameBatch = batch(["private-a", "private-b"].take(nameCount))
        def members = List.of(new ZipMember(size, input), new ZipMember(0, input)).take(memberCount)
        def request = request(nameBatch, members, limits(memberLimit, byteLimit), new ZipProtection.None())
        def log = new ArchiveRefusalLog()

        when:
        def result = ZipArchives.write(request, output)

        then:
        result == new ZipResult.Refused(reason)
        input.attempts == 0
        input.closes == 0
        output.size() == 0
        output.closes == 0
        log.events() == [[DEBUG, message, null]]

        cleanup:
        log?.close()

        where:
        nameCount | memberCount | memberLimit | size | byteLimit || reason                | message
        1         | 0           | 1           | 1L   | 1L        || MEMBER_BATCH_MISMATCH | "ZIP refused: rule=MEMBER_BATCH_MISMATCH stage=PREFLIGHT"
        1         | 1           | 0           | 1L   | 1L        || MEMBER_LIMIT          | "ZIP refused: rule=MEMBER_LIMIT stage=PREFLIGHT"
        1         | 1           | 1           | -1L  | 1L        || INVALID_MEMBER_SIZE   | "ZIP refused: rule=INVALID_MEMBER_SIZE stage=PREFLIGHT"
        1         | 1           | 1           | 1L   | 0L        || INPUT_LIMIT           | "ZIP refused: rule=INPUT_LIMIT stage=PREFLIGHT"
    }

    def "logs an empty archive password refusal exactly once from the encrypted ZIP writer"() {
        given:
        def input = source("private")
        def output = new ArchiveTarget()
        def request = request(batch(["private.txt"]), [new ZipMember(7, input)], limits(1, 7),
                new ZipProtection.Password(ZipEncryption.AES_256, new char[0]))
        def documentLog = new ArchiveRefusalLog()
        def writerLog = new ZipWriterRefusalLog()

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Refused(INVALID_PASSWORD)
            writerLog.events() == [[Level.FINE, "ZIP write refused: rule=nonempty-password operation=open", null]]
            documentLog.events().isEmpty()
            input.attempts == 0
            input.closes == 0
            output.size() == 0
            output.closes == 0
        }

        cleanup:
        writerLog?.close()
        documentLog?.close()
    }

    def "logs only the rule and stage when a member length mismatch prevents completion"() {
        given:
        def input = source("x")
        def output = new ArchiveTarget()
        def request = request(batch(["private"]), [new ZipMember(2, input)], limits(1, 2), new ZipProtection.None())
        def log = new ArchiveRefusalLog()

        when:
        def result = ZipArchives.write(request, output)

        then:
        result == new ZipResult.Refused(STREAM_LENGTH_MISMATCH)
        input.consumed == 1
        !hasCentralDirectory(directory.resolve("partial.zip"), output.toByteArray())
        input.closes == 0
        output.closes == 0
        log.events() == [[DEBUG, "ZIP refused: rule=STREAM_LENGTH_MISMATCH stage=WRITING", null]]

        cleanup:
        log?.close()
    }
}
