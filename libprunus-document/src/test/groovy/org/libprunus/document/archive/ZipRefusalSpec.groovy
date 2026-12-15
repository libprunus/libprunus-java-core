package org.libprunus.document.archive

import static org.libprunus.document.archive.ZipRefusal.*
import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.hasCentralDirectory
import static org.libprunus.document.archive.fixture.NamingFixtures.*

import java.nio.file.Path
import org.libprunus.document.archive.fixture.ArchiveTarget
import spock.lang.Specification
import spock.lang.TempDir

class ZipRefusalSpec extends Specification {
    @TempDir
    Path directory

    def "returns the expected #reason refusal from #operation naming"() {
        given:
        ArchiveNameComparison comparison = input.keys == null
                ? EXACT
                : { String name -> Optional.ofNullable(input.keys.getOrDefault(name, input.otherKey)) }
        def allowance = input.allowance ?: budget()

        when:
        def result = switch (operation) {
            case NamingOperation.REGULAR -> ArchiveNames.regular(input.names, comparison, allowance)
            case NamingOperation.EXPORT ->
                ArchiveNames.export(input.names.collect { exportName(it) }, comparison, allowance)
        }

        then:
        result == new ArchiveNaming.Refused(reason)

        where:
        operation               | input                                                             || reason
        NamingOperation.REGULAR | [names: ["."]]                                                    || INVALID_NAME
        NamingOperation.REGULAR | [names: ["a/x", "b/x"]]                                            || DUPLICATE_NAME
        NamingOperation.REGULAR | [names: ["x"], keys: [:]]                                          || NAME_COMPARISON_UNPROVABLE
        NamingOperation.EXPORT  | [names: ["a", "a", "a"], keys: ["a.txt": "base"], otherKey: "number"] || NAME_COMPARISON_UNPROVABLE
        NamingOperation.REGULAR | [names: ["x"], allowance: budget(1, 0)]                              || NAME_WORK_LIMIT
        NamingOperation.REGULAR | [names: ["x"], allowance: budget(0, 1)]                              || MEMBER_LIMIT
    }

    def "returns #reason without writing an archive for the refused request"() {
        given:
        def target = new ArchiveTarget()

        when:
        def result = writeOne(target: target, sizes: sizes, memberLimit: memberLimit, byteLimit: byteLimit,
                protection: admission)

        then:
        verifyAll {
            result == new ZipResult.Refused(reason)
            target.size() == 0
            target.closes == 0
        }

        where:
        sizes | memberLimit | byteLimit | admission                                                                      || reason
        []    | 1           | 1L        | new ZipProtection.None()                                                     || MEMBER_BATCH_MISMATCH
        [1L]  | 0           | 1L        | new ZipProtection.None()                                                     || MEMBER_LIMIT
        [-1L] | 1           | 1L        | new ZipProtection.None()                                                     || INVALID_MEMBER_SIZE
        [1L]  | 1           | 0L        | new ZipProtection.None()                                                     || INPUT_LIMIT
        [1L]  | 1           | 1L        | new ZipProtection.Password(ZipEncryption.AES_256, INVALID_AES_PASSWORD_VALUE.toCharArray()) || INVALID_PASSWORD
    }

    def "returns a stream length mismatch without completing the archive"() {
        given:
        def target = new ArchiveTarget()

        when:
        def result = writeOne(target: target, sizes: [2L], memberLimit: 1, byteLimit: 2L, protection: new ZipProtection.None())

        then:
        verifyAll {
            result == new ZipResult.Refused(STREAM_LENGTH_MISMATCH)
            !hasCentralDirectory(directory.resolve("refused.zip"), target.toByteArray())
        }
    }

    private static ZipResult writeOne(Map options) {
        def request = request(batch(["member.txt"]), options.sizes.collect { new ZipMember(it, source("x")) },
                limits(options.memberLimit, options.byteLimit), options.protection)
        ZipArchives.write(request, options.target)
    }

    private enum NamingOperation {
        REGULAR,
        EXPORT
    }
}
