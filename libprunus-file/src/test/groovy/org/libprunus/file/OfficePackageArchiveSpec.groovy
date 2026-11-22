package org.libprunus.file

import static org.libprunus.file.OfficePackageMembers.membersOf
import static org.libprunus.file.fixture.OfficeCandidateFixtures.centralOffset
import static org.libprunus.file.fixture.ZipStructureFixtures.centralHeader
import static org.libprunus.file.fixture.ZipStructureFixtures.joined
import static org.libprunus.file.fixture.ZipStructureFixtures.patched
import static org.libprunus.file.fixture.ZipStructureFixtures.unrelated
import static org.libprunus.file.fixture.ZipStructureFixtures.zip64ExtraField

import java.nio.file.Path
import org.libprunus.file.fixture.BinaryPatches
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OpenedInputs
import org.libprunus.file.fixture.ZipStructureFixtures.Region
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageArchiveSpec extends Specification {
    private static final long FIRST_LENGTH = 40
    private static final long LAST_LENGTH = 30

    @TempDir Path directory

    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    private void centralDirectory(byte[] bytes) {
        centralDirectory(bytes, bytes)
    }

    private void centralDirectory(byte[] bytes, byte[] original) {
        def source = opened.open(directory, bytes)
        OfficePackageArchive.centralDirectory(source.input, source.budget, membersOf(original))
    }

    def "an ordinary package whose directory agrees with its members is accepted"() {
        given:
        byte[] bytes = OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))

        when:
        centralDirectory(bytes)

        then:
        noExceptionThrown()
    }

    def "a file with no end record is refused as an invalid ZIP structure"() {
        given:
        byte[] bytes = new byte[size]

        when:
        centralDirectory(bytes)

        then:
        def failure = thrown(EOFException)
        failure.message.startsWith('Invalid Office ZIP')

        where:
        size << [0, 21, 22, 5000]
    }

    def "an end record whose comment length does not reach the end of the file is not trusted"() {
        given:
        byte[] archive = OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))
        byte[] bytes = Arrays.copyOf(archive, archive.length + 1)

        when:
        centralDirectory(bytes)

        then:
        def failure = thrown(EOFException)
        failure.message.startsWith('Invalid Office ZIP')
    }

    def "an end record that does not close the file or declares a wrong directory is refused as an invalid ZIP structure"() {
        given:
        byte[] original = OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))
        byte[] bytes = patched(original.clone(), patches)

        when:
        centralDirectory(bytes, original)

        then:
        def failure = thrown(EOFException)
        failure.message.startsWith('Invalid Office ZIP')

        where:
        patches << [
            [[Region.END, 4, 2, 1]],
            [[Region.END, 6, 2, 1]],
            [[Region.END, 10, 2, 2]],
            [[Region.END, 8, 2, 2], [Region.END, 10, 2, 2]],
            [[Region.END, 16, 4, 0x7fffffffL]],
            [[Region.END, 12, 4, 1]],
            [[Region.END, 8, 2, 0xffff], [Region.END, 10, 2, 0xffff]],
            [[Region.END, 16, 4, 0xffffffffL]],
            [[Region.END, 12, 4, 0xffffffffL]],
            [[Region.END, 20, 2, 1]]
        ]
    }

    def "a ZIP64 end record with one invalid declaration is refused as an invalid ZIP structure"() {
        given:
        byte[] original = OfficeFileFixtures.zip64(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))
        byte[] bytes = patched(original.clone(), patches)

        when:
        centralDirectory(bytes, original)

        then:
        def failure = thrown(EOFException)
        failure.message.startsWith('Invalid Office ZIP')

        where:
        patches << [
            [[Region.LOCATOR, 0, 4, 0]],
            [[Region.LOCATOR, 4, 4, 1]],
            [[Region.LOCATOR, 16, 4, 2]],
            [[Region.LOCATOR, 8, 8, -1L]],
            [[Region.LOCATOR, 8, 8, 0x7fffffffffffffffL]],
            [[Region.RECORD, 0, 4, 0]],
            [[Region.RECORD, 4, 8, 43L]],
            [[Region.RECORD, 4, 8, 1000L]],
            [[Region.RECORD, 16, 4, 1]],
            [[Region.RECORD, 20, 4, 1]],
            [[Region.RECORD, 32, 8, -1L]],
            [[Region.RECORD, 24, 8, 2L]]
        ]
    }

    def "a central directory entry or local header with one invalid field is refused as an invalid ZIP structure"() {
        given:
        byte[] original = OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))
        byte[] bytes = patched(original.clone(), patches)

        when:
        centralDirectory(bytes, original)

        then:
        def failure = thrown(EOFException)
        failure.message.startsWith('Invalid Office ZIP')

        where:
        patches << [
            [[Region.CENTRAL, 0, 4, 0]],
            [[Region.CENTRAL, 28, 2, 60000]],
            [[Region.CENTRAL, 46, 1, 0xc0]],
            [[Region.CENTRAL, 46, 1, 0x58]],
            [[Region.CENTRAL, 24, 4, 1]],
            [[Region.CENTRAL, 20, 4, 1]],
            [[Region.CENTRAL, 16, 4, 1]],
            [[Region.CENTRAL, 10, 2, 0]],
            [[Region.CENTRAL, 42, 4, 0x7fffffffL]],
            [[Region.CENTRAL, 34, 2, 1]],
            [[Region.LOCAL, 0, 4, 0]],
            [[Region.LOCAL, 26, 2, 1]],
            [[Region.LOCAL, 8, 2, 0]],
            [[Region.LOCAL, 6, 2, 0x0001]],
            [[Region.LOCAL, 30, 1, 0x58]]
        ]
    }

    def "a central directory whose first entry leaves no room for the next header is refused as an invalid ZIP structure"() {
        given:
        byte[] original = OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))
        int directoryOffset = centralOffset(original)
        int nameLength = Byte.toUnsignedInt(original[directoryOffset + 28])
        int directorySize = original.length - 22 - directoryOffset
        byte[] bytes = BinaryPatches.patched(original.clone(), directoryOffset + 32, 2, directorySize - 46 - nameLength - 10)

        when:
        centralDirectory(bytes, original)

        then:
        def failure = thrown(EOFException)
        failure.message.startsWith('Invalid Office ZIP')
    }

    def "two directory entries that name the same member are refused as an invalid ZIP structure"() {
        given:
        byte[] bytes = OfficeFileFixtures.zip(['ab': OfficeFileFixtures.utf8('one'), 'cd': OfficeFileFixtures.utf8('two')])
        int directoryOffset = centralOffset(bytes)
        int secondName = directoryOffset + 46 + 2 + 46
        bytes = BinaryPatches.patched(bytes, secondName, 1, (long) ('a' as char))
        bytes = BinaryPatches.patched(bytes, secondName + 1, 1, (long) ('b' as char))

        when:
        centralDirectory(bytes)

        then:
        def failure = thrown(EOFException)
        failure.message.startsWith('Invalid Office ZIP')
    }

    def "a central directory name longer than the remaining physical allowance is complexity"() {
        given:
        byte[] bytes = OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))
        def archive = opened.open(directory, bytes)
        archive.budget.consumePhysicalBytes(archive.budget.remainingPhysicalBytes() - 50)
        int directoryOffset = centralOffset(bytes)

        when:
        OfficePackageArchive.directory(archive.input, archive.budget, membersOf(bytes), 3L, (long) directoryOffset, (long) (bytes.length - 22))

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            archive.budget.remainingPhysicalBytes() == 4
            archive.budget.remainingExpandedBytes() == archive.budget.maximumExpandedBytes()
        }
    }

    def "members laid back to back up to the directory are accepted when the gap after each is its descriptor"() {
        given:
        def spans = [new OfficePackageArchive.Span(FIRST_LENGTH + gap, LAST_LENGTH, false),
                     new OfficePackageArchive.Span(0, FIRST_LENGTH, described)]

        when:
        OfficePackageArchive.requireTiled(spans, FIRST_LENGTH + gap + LAST_LENGTH)

        then:
        noExceptionThrown()

        where:
        described | gap
        false     | 0
        true      | 12
        true      | 16
        true      | 20
        true      | 24
    }

    def "members that leave unexplained bytes, overlap or start past the beginning are refused as an invalid ZIP structure"() {
        given:
        def spans = [new OfficePackageArchive.Span(start, FIRST_LENGTH, described),
                     new OfficePackageArchive.Span(start + FIRST_LENGTH + gap, LAST_LENGTH, false)]

        when:
        OfficePackageArchive.requireTiled(spans, start + FIRST_LENGTH + gap + LAST_LENGTH)

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid Office ZIP structure'

        where:
        start | described | gap
        0     | false     | 1
        0     | false     | -1
        0     | true      | 0
        0     | true      | 13
        0     | true      | 25
        4     | false     | 0
    }

    def "extended attributes are returned unchanged when no declared value needs the ZIP64 extra field"() {
        given:
        def header = centralHeader(0x10L, 0x20L, 0x30L, 4, 0)
        def archive = opened.open(directory, new byte[0])

        when:
        long[] values = OfficePackageArchive.extendedAttributes(archive.input, archive.budget, 0L, header)

        then:
        values == [0x10L, 0x20L, 0x30L, 4L] as long[]
    }

    def "extended attributes resolve every sentinel value from the ZIP64 extra field"() {
        given:
        def header = centralHeader(sizeValue, compressedValue, offsetValue, diskValue, extra.length)
        def archive = opened.open(directory, extra)

        when:
        long[] values = OfficePackageArchive.extendedAttributes(archive.input, archive.budget, 0L, header)

        then:
        values == expected as long[]

        where:
        sizeValue   | compressedValue | offsetValue | diskValue | extra                                                           || expected
        0xffffffffL | 5L              | 6L          | 0         | zip64ExtraField(8, [100L])                                                 || [100L, 5L, 6L, 0L]
        7L          | 0xffffffffL     | 6L          | 0         | zip64ExtraField(8, [200L])                                                 || [7L, 200L, 6L, 0L]
        7L          | 5L              | 0xffffffffL | 0         | zip64ExtraField(8, [300L])                                                 || [7L, 5L, 300L, 0L]
        7L          | 5L              | 6L          | 0xffff    | zip64ExtraField(4, [])                                                     || [7L, 5L, 6L, 9L]
        0xffffffffL | 0xffffffffL     | 0xffffffffL | 0xffff    | zip64ExtraField(28, [100L, 200L, 300L])                                    || [100L, 200L, 300L, 9L]
        0xffffffffL | 5L              | 6L          | 0         | joined(unrelated(), zip64ExtraField(8, [100L]))                                   || [100L, 5L, 6L, 0L]
    }

    def "an invalid ZIP64 extra field is refused as an invalid ZIP structure"() {
        given:
        def header = centralHeader(0xffffffffL, 0xffffffffL, 0L, 0, extra.length)
        def archive = opened.open(directory, extra)

        when:
        OfficePackageArchive.extendedAttributes(archive.input, archive.budget, 0L, header)

        then:
        def failure = thrown(EOFException)
        failure.message.startsWith('Invalid Office ZIP')

        where:
        extra << [
            unrelated(),
            joined(zip64ExtraField(16, [100L, 200L]), zip64ExtraField(16, [100L, 200L])),
            zip64ExtraField(8, [100L]),
            zip64ExtraField(16, [100L, -1L]),
            joined([1, 0, 40, 0] as byte[], new byte[16]),
            [1, 0] as byte[],
            zip64ExtraField(16, [-5L, 100L])
        ]
    }

    def "a local header name longer than the remaining physical allowance is complexity"() {
        given:
        byte[] bytes = OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))
        byte[] name = '[Content_Types].xml'.bytes
        int flags = Byte.toUnsignedInt(bytes[6]) | Byte.toUnsignedInt(bytes[7]) << 8
        int method = Byte.toUnsignedInt(bytes[8]) | Byte.toUnsignedInt(bytes[9]) << 8
        def archive = opened.open(directory, bytes)
        archive.budget.consumePhysicalBytes(archive.budget.remainingPhysicalBytes() - 30 - name.length + 1)

        when:
        OfficePackageArchive.localHeader(archive.input, archive.budget, 0L, name, method, flags)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            archive.budget.remainingPhysicalBytes() == name.length - 1
            archive.budget.remainingExpandedBytes() == archive.budget.maximumExpandedBytes()
        }
    }
}
