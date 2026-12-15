package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.BinaryPatches
import org.libprunus.file.fixture.CompoundFilePatches
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OpenedInputs
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

class CompoundFileSectorsSpec extends Specification {
    @Shared private byte[] compoundImage = OfficeFileFixtures.compound()

    @TempDir Path directory

    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    def "a well formed file loads its allocation and serves chains reads and lookups"() {
        given:
        byte[] bytes = compoundImage

        when:
        def sectors = OpenedCompoundFile.open(opened, directory, bytes).sectors
        int next = sectors.next(1)
        byte[] page = new byte[512]
        sectors.readPage(3, page)

        then:
        verifyAll {
            next == CompoundFileHeader.END
            page == Arrays.copyOfRange(bytes, 4 * 512, 5 * 512)
        }
    }

    def "a header or allocation table with one invalid declaration is refused as an invalid structure"() {
        given:
        byte[] bytes = BinaryPatches.patched(compoundImage.clone(), offset, 4, value)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).sectors

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        offset | value
        76     | 10
        76     | -5
        80     | 1
        44     | 2
        512    | -2
        516    | 10
        516    | -5
        528    | 7
        524    | -3
        524    | -4
    }

    def "a difat chain that disagrees with the header is refused as an invalid structure"() {
        given:
        byte[] bytes = BinaryPatches.patched(compoundImage.clone(), 68, 4, 3)
        bytes = BinaryPatches.patched(bytes, 72, 4, difatCount)
        bytes = CompoundFilePatches.difatSector(bytes, 3, next)
        bytes = CompoundFilePatches.fatEntry(bytes, 3, CompoundFileHeader.DIFAT)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).sectors

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        difatCount | next
        2          | -2
        1          | 10
        1          | -5
    }

    def "a difat chain that revisits a sector is complexity rather than an invalid structure"() {
        given:
        byte[] bytes = BinaryPatches.patched(compoundImage.clone(), 68, 4, 3)
        bytes = BinaryPatches.patched(bytes, 72, 4, 2)
        bytes = CompoundFilePatches.difatSector(bytes, 3, 3)
        bytes = CompoundFilePatches.fatEntry(bytes, 3, CompoundFileHeader.DIFAT)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        OpenedCompoundFile.open(opened, directory, bytes, budget)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
        }
    }

    def "a difat sector whose allocation entry is not the difat marker is refused as an invalid structure"() {
        given:
        byte[] bytes = BinaryPatches.patched(compoundImage.clone(), 68, 4, 3)
        bytes = BinaryPatches.patched(bytes, 72, 4, 1)
        bytes = CompoundFilePatches.difatSector(bytes, 3, -2)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).sectors

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'
    }

    def "a file allocation table sector listed twice is refused as an invalid structure"() {
        given:
        byte[] bytes = BinaryPatches.patched(compoundImage.clone(), 44, 4, 2)
        bytes = BinaryPatches.patched(bytes, 80, 4, 0)

        when:
        OpenedCompoundFile.open(opened, directory, bytes).sectors

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'
    }

    def "an unallocated entry inside the file is a valid link"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, CompoundFilePatches.fatEntry(compoundImage.clone(), 3, CompoundFileHeader.FREE)).sectors

        when:
        int next = sectors.next(3)

        then:
        next == CompoundFileHeader.FREE
    }

    def "claiming a sector that the allocation tables own as a directory is refused as an invalid structure"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, compoundImage).sectors

        when:
        sectors.claimDirectory(0)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'
    }

    def "claiming a directory sector twice is complexity"() {
        given:
        def compound = OpenedCompoundFile.open(opened, directory, compoundImage)
        def sectors = compound.sectors
        sectors.claimDirectory(1)
        int claimedBefore = sectors.claimed.size()

        when:
        sectors.claimDirectory(1)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            sectors.claimed.size() == claimedBefore
            compound.budget.remainingExpandedBytes() == compound.budget.maximumExpandedBytes()
        }
    }

    def "a chain owner counter that has run out is complexity and issues no further owner"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, compoundImage).sectors
        sectors.nextChainOwner = Integer.MAX_VALUE

        when:
        sectors.chainOwner()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            sectors.nextChainOwner == Integer.MAX_VALUE
        }
    }

    def "a chain owner counter below its limit issues the next owner and advances"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, compoundImage).sectors
        sectors.nextChainOwner = Integer.MAX_VALUE - 1

        when:
        int owner = sectors.chainOwner()

        then:
        verifyAll {
            owner == Integer.MAX_VALUE - 1
            sectors.nextChainOwner == Integer.MAX_VALUE
        }
    }

    def "reading the next sector outside the file is refused as an invalid structure"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, compoundImage).sectors

        when:
        sectors.next(sector)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        sector << [-1, 4, 99]
    }

    def "reading a page outside the file or of the wrong size is refused as an invalid structure"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, compoundImage).sectors

        when:
        sectors.readPage(sector, new byte[size])

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        sector | size
        -1     | 512
        4      | 512
        1      | 511
    }

    def "a mini stream with an impossible size is refused as an invalid structure"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, compoundImage).sectors

        when:
        sectors.prepareMiniStream(3, size)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        size << [-1L, 2049L, 65L]
    }

    def "a mini allocation table entry that points outside the mini stream is refused as an invalid structure"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, CompoundFilePatches.miniFatEntry(compoundImage.clone(), index, value)).sectors

        when:
        sectors.prepareMiniStream(3, 64)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        index | value
        0     | 5
        0     | -5
        1     | 7
    }

    def "a stream whose size is negative or exceeds the file is refused as an invalid structure"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, compoundImage).sectors
        sectors.prepareMiniStream(3, 64)

        when:
        sectors.stream(0, size)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        size << [-1L, 100000L]
    }

    def "a mini stream chain that leaves the mini stream or has the wrong length is refused as an invalid structure"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, CompoundFilePatches.miniFatEntry(compoundImage.clone(), 0, -2)).sectors
        sectors.prepareMiniStream(3, 64)

        when:
        sectors.stream(start, size)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        start | size
        5     | 32
        -3    | 32
        1     | 32
        0     | 100
    }

    def "a mini stream chain that loops is complexity"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, CompoundFilePatches.miniFatEntry(compoundImage.clone(), 0, 0)).sectors
        sectors.prepareMiniStream(3, 64)
        def budget = sectors.budget

        when:
        sectors.stream(0, 32)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
        }
    }

    def "two streams that share a mini sector are refused as an invalid structure"() {
        given:
        def sectors = OpenedCompoundFile.open(opened, directory, compoundImage).sectors
        sectors.prepareMiniStream(3, 64)
        sectors.stream(0, 32)

        when:
        sectors.stream(0, 32)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'
    }

    def "the sectors needed for a size round up to whole sectors"() {
        when:
        long count = CompoundFileSectors.sectorsFor(size, sectorSize)

        then:
        count == expected

        where:
        size | sectorSize || expected
        0    | 64         || 0
        1    | 64         || 1
        64   | 64         || 1
        65   | 64         || 2
        4096 | 512        || 8
    }

    def "an integer is read from four little endian bytes with the high bit preserved"() {
        when:
        int value = LittleEndian.int32(bytes as byte[], 1)

        then:
        value == expected

        where:
        bytes                                   || expected
        [0, 1, 0, 0, 0]                          || 1
        [0, 0xFE, 0xFF, 0xFF, 0xFF]            || -2
        [0, 0, 0, 0, 0x80]                      || Integer.MIN_VALUE
        [0, 0, 0, 1, 0]                          || 65536
    }
}
