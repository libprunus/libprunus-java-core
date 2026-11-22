package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.BinaryPatches
import org.libprunus.file.fixture.CompoundFilePatches
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OpenedInputs
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.TempDir

class CompoundFileDirectorySpec extends Specification {
    @TempDir Path directory

    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    def "the directory marks a package as encrypted only when exactly one top level encrypted package stream exists"() {
        given:
        byte[] bytes = OfficeFileFixtures.compound(version, true, protection)

        when:
        boolean result = OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        result

        where:
        version | protection
        3       | OfficeFileFixtures.Protection.MARKER_ONLY
        3       | OfficeFileFixtures.Protection.PASSWORD
        4       | OfficeFileFixtures.Protection.RIGHTS_MANAGED
    }

    def "an encrypted package stream nested inside a storage does not mark the package as encrypted"() {
        given:
        byte[] bytes = OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD)
        bytes = CompoundFilePatches.directoryEntry(bytes, 1, '', 0, 0, 0)
        bytes = CompoundFilePatches.directoryEntry(bytes, 2, 'Folder', 1, 0, 0)
        bytes = CompoundFilePatches.directoryField(bytes, 2, CompoundFilePatches.CHILD_FIELD, 4, 3)
        bytes = CompoundFilePatches.directoryEntry(bytes, 3, 'EncryptedPackage', 2, 0, 32)
        bytes = CompoundFilePatches.directoryField(bytes, 0, CompoundFilePatches.CHILD_FIELD, 4, 2)

        when:
        boolean result = OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        !result
    }

    def "a directory entry with one invalid field is refused as an invalid structure"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryField(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), entry, field, width, value)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        def failure = thrown(EOFException)
        failure.message == message

        where:
        entry | field | width | value       || message
        1     | 66    | 1     | 3           || 'Invalid compound directory type'
        0     | 66    | 1     | 2           || 'Invalid compound file structure'
        0     | 68    | 4     | 2           || 'Invalid compound file structure'
        0     | 72    | 4     | 2           || 'Invalid compound file structure'
        1     | 72    | 4     | 3           || 'Invalid compound file structure'
        2     | 66    | 1     | 5           || 'Invalid compound file structure'
        1     | 76    | 4     | 2           || 'Invalid compound file structure'
        1     | 68    | 4     | 100         || 'Invalid compound file structure'
        1     | 72    | 4     | 0           || 'Invalid compound file structure'
        1     | 76    | 4     | -5          || 'Invalid compound file structure'
        1     | 64    | 2     | 2           || 'Invalid compound file structure'
        1     | 64    | 2     | 66          || 'Invalid compound file structure'
        1     | 64    | 2     | 5           || 'Invalid compound file structure'
        1     | 67    | 1     | 2           || 'Invalid compound file structure'
        1     | 120   | 8     | -1          || 'Invalid compound file structure'
        1     | 120   | 8     | 0x80000001L || 'Invalid compound file structure'
        1     | 80    | 1     | 1           || 'Invalid compound file structure'
        1     | 95    | 1     | 1           || 'Invalid compound file structure'
        1     | 100   | 8     | 1           || 'Invalid compound file structure'
        1     | 108   | 8     | 1           || 'Invalid compound file structure'
        0     | 100   | 8     | 1           || 'Invalid compound file structure'
        1     | 116   | 4     | 5           || 'Invalid compound file structure'
        1     | 116   | 4     | -3          || 'Invalid compound file structure'
        1     | 120   | 8     | 100000      || 'Invalid compound file structure'
    }

    def "a directory entry with a forbidden or malformed name is refused as an invalid structure"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryEntry(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), 2, name, 2, -2, 0)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid compound file structure'

        where:
        name << ['A/B', 'A\\B', 'A:B', 'A!B', 'A\u0000B']
    }

    def "a root entry that is not the root storage named Root Entry is refused as an invalid structure"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryEntry(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), 0, 'Root Entrx', 5, 3, 64)
        bytes = CompoundFilePatches.directoryField(bytes, 0, CompoundFilePatches.CHILD_FIELD, 4, 1)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid compound file structure'
    }

    def "a red entry directly under a red entry is refused as an invalid structure"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryField(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), 1, CompoundFilePatches.COLOR_FIELD, 1, 0)
        bytes = CompoundFilePatches.directoryField(bytes, 2, CompoundFilePatches.COLOR_FIELD, 1, 0)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid compound file structure'
    }

    def "a left child whose name sorts after its parent is refused as an invalid structure"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryEntry(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), 2, 'EncryptedPackageXY', 2, -2, 0)
        bytes = CompoundFilePatches.directoryField(bytes, 1, CompoundFilePatches.LEFT_FIELD, 4, 2)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid compound file structure'
    }

    def "a storage that declares a start sector or a size is refused as an invalid structure"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryEntry(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), 2, 'Folder', 1, start, size)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid compound file structure'

        where:
        start | size
        5     | 0
        0     | 7
    }

    def "an entry reachable through two different parents is refused as an invalid structure"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryEntry(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), 1, 'AAAA', 1, 0, 0)
        bytes = CompoundFilePatches.directoryField(bytes, 1, CompoundFilePatches.CHILD_FIELD, 4, 2)
        bytes = CompoundFilePatches.directoryField(bytes, 1, CompoundFilePatches.RIGHT_FIELD, 4, 3)
        bytes = CompoundFilePatches.directoryEntry(bytes, 2, 'C', 2, -2, 0)
        bytes = CompoundFilePatches.directoryEntry(bytes, 3, 'AAAAA', 1, 0, 0)
        bytes = CompoundFilePatches.directoryField(bytes, 3, CompoundFilePatches.CHILD_FIELD, 4, 2)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid compound file structure'
    }

    def "a red entry may have black children"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryField(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), 1, CompoundFilePatches.COLOR_FIELD, 1, 0)

        when:
        boolean result = OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        result
    }

    def "an entry that is its own ancestor is complexity rather than an invalid structure"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryField(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), 2, CompoundFilePatches.LEFT_FIELD, 4, 1)
        def compound = OpenedCompoundFile.open(opened, directory, bytes)

        when:
        compound.encrypted()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            compound.budget.remainingExpandedBytes() == compound.budget.maximumExpandedBytes()
            compound.budget.depth == 0
        }
    }

    def "a version 4 file whose header declares a different directory sector count is refused as an invalid structure"() {
        given:
        byte[] bytes = BinaryPatches.patched(OfficeFileFixtures.compound(4), 40, 4, 2)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).encrypted()

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid compound file structure'
    }

    def "a directory whose pending entries outgrow the directory is complexity"() {
        given:
        byte[] bytes = CompoundFilePatches.directoryEntry(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), 1, 'A', 1, 0, 0)
        bytes = CompoundFilePatches.directoryEntry(bytes, 2, 'B', 1, 0, 0)
        [1, 2].each { entry -> bytes = CompoundFilePatches.directoryField(bytes, entry, CompoundFilePatches.LEFT_FIELD, 4, 2 + (entry - 1)) }
        [1, 2].each { entry -> bytes = CompoundFilePatches.directoryField(bytes, entry, CompoundFilePatches.RIGHT_FIELD, 4, 2 + (entry - 1)) }
        [1, 2].each { entry -> bytes = CompoundFilePatches.directoryField(bytes, entry, CompoundFilePatches.CHILD_FIELD, 4, 2 + (entry - 1)) }
        def compound = OpenedCompoundFile.open(opened, directory, bytes)

        when:
        compound.encrypted()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            compound.budget.remainingExpandedBytes() == compound.budget.maximumExpandedBytes()
            compound.budget.depth == 0
        }
    }

    def "names compare by length first and then by upper cased characters"() {
        when:
        int result = CompoundFileDirectory.compare(left, right)

        then:
        Integer.signum(result) == expected

        where:
        left   | right  || expected
        'AB'   | 'ABC'  || -1
        'ABC'  | 'AB'   || 1
        'abc'  | 'ABC'  || 0
        'abd'  | 'abc'  || 1
        'abc'  | 'abd'  || -1
        ''     | ''     || 0
    }
}
