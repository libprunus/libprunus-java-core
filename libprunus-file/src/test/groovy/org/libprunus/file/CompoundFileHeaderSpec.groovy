package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.BinaryPatches
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OpenedInputs
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.TempDir

class CompoundFileHeaderSpec extends Specification {
    @TempDir Path directory

    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    def "a well formed header of either version is read with every field it declares"() {
        given:
        byte[] bytes = OfficeFileFixtures.compound(version)
        def input = opened.open(directory, bytes).input

        when:
        def header = CompoundFileHeader.read(input)

        then:
        verifyAll {
            header.version() == version
            header.sectorSize() == sectorSize
            header.sectorCount() == 4
            header.directoryCount() == directoryCount
            header.fatCount() == 1
            header.directoryStart() == 1
            header.miniFatStart() == 2
            header.miniFatCount() == 1
            header.difatStart() == CompoundFileHeader.END
            header.difatCount() == 0
            header.initialFatSectors().length == 109
            header.initialFatSectors()[0] == 0
            header.initialFatSectors()[1] == CompoundFileHeader.FREE
        }

        where:
        version | sectorSize | directoryCount
        3       | 512        | 0
        4       | 4096       | 1
    }

    def "a header with a single invalid field is refused as an invalid structure"() {
        given:
        byte[] bytes = BinaryPatches.patched(OfficeFileFixtures.compound(version), offset, width, value)
        def input = opened.open(directory, bytes).input

        when:
        CompoundFileHeader.read(input)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        version | offset | width | value
        3       | 0      | 1     | 0
        3       | 8      | 1     | 1
        3       | 23     | 1     | 1
        3       | 26     | 2     | 5
        3       | 28     | 2     | 0xfeff
        3       | 30     | 2     | 12
        4       | 30     | 2     | 9
        3       | 32     | 2     | 7
        3       | 34     | 1     | 1
        3       | 39     | 1     | 1
        3       | 40     | 4     | -1
        3       | 40     | 4     | 1
        3       | 40     | 4     | 1000
        4       | 40     | 4     | 0
        4       | 40     | 4     | 1000
        4       | 600    | 1     | 1
        3       | 44     | 4     | 0
        3       | 44     | 4     | -1
        3       | 44     | 4     | 1000
        3       | 48     | 4     | -1
        3       | 48     | 4     | 4
        3       | 56     | 4     | 4095
        3       | 64     | 4     | -1
        3       | 64     | 4     | 1000
        3       | 64     | 4     | 0
        3       | 60     | 4     | -1
        3       | 60     | 4     | 4
        3       | 72     | 4     | -1
        3       | 72     | 4     | 1000
        3       | 72     | 4     | 1
        3       | 68     | 4     | 0
    }

    def "header fields exactly at their upper limits are accepted"() {
        given:
        byte[] bytes = BinaryPatches.patchedAll(OfficeFileFixtures.compound(version), patches)
        def input = opened.open(directory, bytes).input

        when:
        def header = CompoundFileHeader.read(input)

        then:
        header.version() == version

        where:
        version | patches
        3       | [[44, 4, 4]]
        3       | [[48, 4, 3]]
        3       | [[64, 4, 4]]
        3       | [[60, 4, 3]]
        3       | [[68, 4, 3], [72, 4, 4]]
        3       | [[68, 4, 0], [72, 4, 1]]
        4       | [[40, 4, 4]]
        4       | [[40, 4, 1]]
    }

    def "a file with exactly as many sectors as one allocation table addresses is accepted"() {
        given:
        byte[] bytes = Arrays.copyOf(OfficeFileFixtures.compound(), 512 * 129)
        def input = opened.open(directory, bytes).input

        when:
        def header = CompoundFileHeader.read(input)

        then:
        verifyAll {
            header.sectorCount() == 128
            header.fatCount() == 1
        }
    }

    def "a file whose size does not fit whole sectors after the header is refused as an invalid structure"() {
        given:
        byte[] bytes = BinaryPatches.resized(OfficeFileFixtures.compound(version), delta)
        def input = opened.open(directory, bytes).input

        when:
        CompoundFileHeader.read(input)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'

        where:
        version | delta
        3       | 1
        3       | -1
        3       | -2048
        4       | -1
    }

    def "a file with more sectors than the file allocation tables it declares can address is refused as an invalid structure"() {
        given:
        byte[] bytes = Arrays.copyOf(OfficeFileFixtures.compound(), 512 * 200)
        def input = opened.open(directory, bytes).input

        when:
        CompoundFileHeader.read(input)

        then:
        def failure = thrown(CompoundFileHeader.InvalidStructure)
        failure.message == 'Invalid compound file structure'
    }
}
