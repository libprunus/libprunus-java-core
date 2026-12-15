package org.libprunus.document.archive

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.*
import static org.libprunus.document.archive.fixture.NamingFixtures.*

import java.nio.file.Path
import java.util.function.BooleanSupplier
import org.libprunus.document.archive.fixture.ArchiveTarget
import org.libprunus.document.archive.fixture.MeasuredInput
import spock.lang.Specification
import spock.lang.TempDir

class ZipArchivesStreamingIntegrationSpec extends Specification {
    private static final List<String> NAMES = ["first.bin", "later.bin"]

    @TempDir
    Path directory

    def "cancels at #stage without finishing the archive or reading beyond that point in #mode"() {
        given:
        def contents = [incompressible(), [5, 6, 7] as byte[]]
        def password = PASSWORD_VALUE.toCharArray()
        def inputs = measuredSources(contents)
        int firstBlockSize = contents[0].length.intdiv(2)
        inputs[0].blockSize = firstBlockSize
        def output = new ArchiveTarget()
        BooleanSupplier cancelled = {
            switch (stage) {
                case CancelStage.MEMBER_CONTENT -> inputs[0].consumed >= firstBlockSize
                case CancelStage.EOF_PROBE -> inputs[0].consumed == contents[0].length
                case CancelStage.BETWEEN_MEMBERS -> inputs[0].eofReads == 1
                case CancelStage.BEFORE_DIRECTORY -> inputs[1].eofReads == 1
            }
        }
        def expectedConsumed = switch (stage) {
            case CancelStage.MEMBER_CONTENT -> [firstBlockSize, 0]
            case CancelStage.EOF_PROBE, CancelStage.BETWEEN_MEMBERS -> [contents[0].length, 0]
            case CancelStage.BEFORE_DIRECTORY -> contents*.length
        }

        when:
        def result = ZipArchives.write(requestFor(inputs, contents, protection(mode, password), cancelled), output)

        then:
        verifyAll {
            result == new ZipResult.Cancelled()
            !hasCentralDirectory(directory.resolve("cancelled.zip"), output.toByteArray())
            inputs*.consumed == expectedConsumed
            inputs*.eofReads == expectedEofReads
            (inputs[1].attempts > 0) == (stage == CancelStage.BEFORE_DIRECTORY)
            inputs*.closes == [0, 0]
            output.closes == 0
        }

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        [mode, stage, expectedEofReads] << MODES.collectMany { mode ->
            [
                [mode, CancelStage.MEMBER_CONTENT, [0, 0]],
                [mode, CancelStage.EOF_PROBE, [0, 0]],
                [mode, CancelStage.BETWEEN_MEMBERS, [1, 0]],
                [mode, CancelStage.BEFORE_DIRECTORY, [1, 1]]
            ]
        }
    }

    def "fails at the separate archive byte bound when the central directory or end record crosses it after all members are read"() {
        given:
        def contents = ["one".getBytes(UTF_8), "two".getBytes(UTF_8)]
        def password = PASSWORD_VALUE.toCharArray()
        def protection = protection(mode, password)
        def control = new ArchiveTarget()
        assert ZipArchives.write(requestFor(measuredSources(contents), contents, protection), control) instanceof ZipResult.Written
        def baseline = control.toByteArray()
        def directoryStart = directoryOffset(baseline)
        def output = new ArchiveTarget(limit: stopInDirectory ? directoryStart + 5 : baseline.length - 1)
        def inputs = measuredSources(contents)

        when:
        ZipArchives.write(requestFor(inputs, contents, protection), output)

        then:
        def failure = thrown(IOException)
        verifyAll {
            failure.is(output.failure)
            inputs*.consumed == contents*.length
            inputs*.eofReads == [1, 1]
            inputs*.closes == [0, 0]
            output.size() == output.limit
            output.closes == 0
            !hasCentralDirectory(directory.resolve("bounded.zip"), output.toByteArray())
        }

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        [mode, stopInDirectory] << [MODES, [true, false]].combinations()
    }

    def "writes a complete archive at the exact archive byte limit in #mode"() {
        given:
        def contents = ["one".getBytes(UTF_8), "two".getBytes(UTF_8)]
        def password = PASSWORD_VALUE.toCharArray()
        def protection = protection(mode, password)
        def control = new ArchiveTarget()
        assert ZipArchives.write(requestFor(measuredSources(contents), contents, protection), control) == new ZipResult.Written(control.size())
        def output = new ArchiveTarget(limit: control.size())
        def inputs = measuredSources(contents)

        when:
        def result = ZipArchives.write(requestFor(inputs, contents, protection), output)

        then:
        verifyAll {
            result == new ZipResult.Written(output.size())
            output.size() == output.limit
            verifyArchive(file: directory.resolve("exact.zip"), archive: output.toByteArray(), passwordChars: password,
                    mode: mode, names: NAMES, contents: contents).size() == NAMES.size()
        }

        cleanup:
        Arrays.fill(password, (char) 0)

        where:
        mode << MODES
    }

    def "writes a generated member at its sealed length with #unusedBytes unused reserved bytes"() {
        given:
        def sealed = "generated café\n".getBytes(UTF_8)
        def existing = "existing".getBytes(UTF_8)
        def contents = [sealed, existing]
        def inputs = measuredSources(contents)
        def output = new ArchiveTarget()
        def names = ["generated.txt", "existing.txt"]
        def request = request(batch(names), [new ZipMember(sealed.length, inputs[0]), new ZipMember(existing.length, inputs[1])],
                limits(2, sealed.length + existing.length + unusedBytes), new ZipProtection.None())

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Written(output.size())
            verifyArchive(file: directory.resolve("generated.zip"), archive: output.toByteArray(), passwordChars: null,
                    mode: null, names: names, contents: contents).size() == names.size()
            inputs*.consumed == contents*.length
            inputs*.eofReads == [1, 1]
            inputs*.closes == [0, 0]
            output.closes == 0
        }

        where:
        unusedBytes << [0, 12]
    }

    def "refuses a generated member declared at a reservation larger than its sealed length"() {
        given:
        def sealed = "generated café\n".getBytes(UTF_8)
        def generated = new MeasuredInput(sealed)
        def existing = source("existing")
        def reserved = sealed.length + 12
        def output = new ArchiveTarget()
        def request = request(batch(["generated.txt", "existing.txt"]),
                [new ZipMember(reserved, generated), new ZipMember(8, existing)],
                limits(2, reserved + 8), new ZipProtection.None())

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            result == new ZipResult.Refused(ZipRefusal.STREAM_LENGTH_MISMATCH)
            !hasCentralDirectory(directory.resolve("unsealed.zip"), output.toByteArray())
            generated.consumed == sealed.length
            generated.eofReads == 1
            existing.attempts == 0
            [generated.closes, existing.closes, output.closes] == [0, 0, 0]
        }
    }

    private static List<MeasuredInput> measuredSources(List<byte[]> contents) {
        contents.collect { new MeasuredInput(it) }
    }

    private static ZipRequest requestFor(List<MeasuredInput> inputs, List<byte[]> contents, ZipProtection protection,
            BooleanSupplier cancelled = RUNNING) {
        def members = inputs.withIndex().collect { input, index -> new ZipMember(contents[index].length, input) }
        request(names: batch(NAMES), members: members, limits: limits(NAMES.size(), contents.sum { it.length }),
                protection: protection, cancelled: cancelled)
    }

    private enum CancelStage {
        MEMBER_CONTENT,
        EOF_PROBE,
        BETWEEN_MEMBERS,
        BEFORE_DIRECTORY
    }
}
