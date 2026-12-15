package org.libprunus.file

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OpenedInputs
import org.libprunus.file.fixture.ZipFields
import org.libprunus.file.fixture.ZipImages
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.TempDir

class OfficeZipDirectorySpec extends Specification {
    private static final int MEMBER_COUNT = 3
    private static final int GENEROUS = 100
    private static final int DECLARED_ABOVE_BOUND = 1000
    private static final int CENTRAL_SIGNATURE_OFFSET = 0
    private static final String INCONSISTENT = 'INCONSISTENT_ENTRY'
    private static final String TOO_MANY = 'MEMBERS'
    private static final String ACCEPTED = 'ACCEPTED'

    @TempDir Path directory
    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    private ZipImages.Image image(boolean zip64 = false) {
        ZipImages.build(ZipImages.packageEntries(OfficePackageFixtures.wordParts()), zip64)
    }

    private OpenedInputs.OpenedFile open(byte[] bytes, int maximum = GENEROUS) {
        opened.open(directory, bytes, new FileInspectionBudgetBuilder().maximumMembers(maximum).build())
    }

    private OfficeZipEndRecords.Validated validate(byte[] bytes, int maximum = GENEROUS) {
        def file = open(bytes, maximum)
        OfficeZipDirectory.validate(file.input, file.budget)
    }

    private String verdictOf(byte[] bytes, int maximum = GENEROUS) {
        try {
            validate(bytes, maximum)
            ACCEPTED
        } catch (OfficePackageAbort stopped) {
            ((OfficePackageInspection.Rejected) stopped.result()).reason().name()
        }
    }

    def "validate reports the range of an ordinary directory and the end record that selects it"() {
        given:
        def built = image()

        expect:
        validate(built.bytes) == new OfficeZipEndRecords.Validated(
                new OfficeZipDirectory(built.directoryStart, built.endRecord, MEMBER_COUNT), built.endRecord)
    }

    def "validate reads a ZIP64 directory through its locator and extended record"() {
        given:
        def built = image(true)

        expect:
        validate(built.bytes).directory() == new OfficeZipDirectory(built.directoryStart, built.zip64Record, MEMBER_COUNT)
    }

    def "validate charges the members of the directory to the budget"() {
        given:
        def built = image()
        def file = open(built.bytes)

        when:
        OfficeZipDirectory.validate(file.input, file.budget)

        then:
        file.budget.remainingMembers() == GENEROUS - MEMBER_COUNT
    }

    def "a member count exactly at the bound is accepted and one fewer is refused as too many members"() {
        given:
        def built = image()

        expect:
        verdictOf(built.bytes, MEMBER_COUNT) == ACCEPTED
        verdictOf(built.bytes, MEMBER_COUNT - 1) == TOO_MANY
    }

    def "refuses by actual records when the declared count is within the bound but more records follow"() {
        given:
        def built = ZipFields.applied(ZipFields.applied(image(), 'end', 'members', 1), 'end', 'diskMembers', 1)

        expect:
        verdictOf(built.bytes, 2) == TOO_MANY
    }

    def "a declared member count above the bound is refused as too many members before the records are walked"() {
        given:
        def built = ZipFields.applied(ZipFields.applied(image(), 'end', 'members', DECLARED_ABOVE_BOUND), 'end', 'diskMembers', DECLARED_ABOVE_BOUND)

        expect:
        verdictOf(built.bytes) == TOO_MANY
    }

    def "refuses a central record whose signature is wrong or whose variable fields run past the directory"() {
        given:
        def built = image()

        expect:
        verdictOf(ZipFields.patched(built, 'central', field, value, 1)) == INCONSISTENT

        where:
        field          | value
        'signature'    | 0
        'nameLength'   | 60000
        'extraLength'  | 60000
        'commentLength'| 60000
    }

    def "refuses a directory too short to hold a whole central record"() {
        given:
        byte[] bytes = ZipImages.build([], false).bytes
        byte[] shortDirectory = ZipImages.concat(new byte[10], bytes)
        def image = new ZipImages.Image(bytes: shortDirectory, endRecord: 10)
        byte[] patched = ZipFields.patched(ZipFields.applied(ZipFields.applied(image, 'end', 'size', 10), 'end', 'start', 0), 'end', 'size', 10)

        expect:
        verdictOf(patched) == INCONSISTENT
    }

    def "a central record that ends exactly where the directory ends is counted"() {
        given:
        def built = ZipImages.build([ZipImages.entry('', new byte[0]), ZipImages.entry('a', new byte[0])])

        expect:
        validate(built.bytes, 2).directory().members() == 2
    }

    def "spanning describes a directory that ends where the next record starts and refuses any other shape"() {
        expect:
        OfficeZipDirectory.spanningFrom(start).size(size).members(members).endingAt(end) == expected

        where:
        start | size | members | end || expected
        10    | 40   | 3       | 50  || new OfficeZipDirectory(10, 50, 3)
        0     | 0    | 0       | 0   || new OfficeZipDirectory(0, 0, 0)
        -1    | 51   | 3       | 50  || null
        51    | 0    | 3       | 50  || null
        10    | 39   | 3       | 50  || null
        10    | 41   | 3       | 50  || null
    }

    def "validateRecords tells a directory that holds exactly its declared records from one that does not"() {
        given:
        def built = image()
        def file = open(built.bytes)

        expect:
        new OfficeZipDirectory(built.directoryStart, built.directoryEnd, declared).validateRecords(file.input, GENEROUS) == valid

        where:
        declared             || valid
        MEMBER_COUNT         || true
        MEMBER_COUNT - 1     || false
        MEMBER_COUNT + 1     || false
    }

    def "validateRecords refuses a declared count above the maximum as too many members"() {
        given:
        def built = image()
        def file = open(built.bytes)

        when:
        new OfficeZipDirectory(built.directoryStart, built.directoryEnd, MEMBER_COUNT).validateRecords(file.input, MEMBER_COUNT - 1)

        then:
        OfficePackageAbort stopped = thrown()
        stopped.result() == new OfficePackageInspection.Rejected(OfficePackageRefusal.MEMBERS)
    }

    def "readRecords hands every central record header and its offset to the reader in directory order"() {
        given:
        def built = image()
        def file = open(built.bytes)
        List<Long> offsets = []
        List<Integer> signatures = []

        when:
        new OfficeZipDirectory(built.directoryStart, built.directoryEnd, MEMBER_COUNT).readRecords(file.input,
                { ByteBuffer header, long offset ->
                    offsets << offset
                    signatures << header.getInt(CENTRAL_SIGNATURE_OFFSET)
                } as OfficeZipDirectory.RecordReader)

        then:
        verifyAll {
            offsets == built.entries*.centralOffset
            signatures == [OfficeZipRecords.CENTRAL_SIGNATURE] * MEMBER_COUNT
        }
    }

    def "readRecords refuses a directory that does not hold its declared records as inconsistent"() {
        given:
        def built = image()
        def file = open(built.bytes)

        when:
        new OfficeZipDirectory(built.directoryStart, built.directoryEnd, MEMBER_COUNT + 1).readRecords(file.input,
                { ByteBuffer header, long offset -> } as OfficeZipDirectory.RecordReader)

        then:
        OfficePackageAbort stopped = thrown()
        stopped.result() == new OfficePackageInspection.Rejected(OfficePackageRefusal.INCONSISTENT_ENTRY)
    }

    def "centralRecordBytes adds the three variable lengths to the fixed record size"() {
        given:
        def header = ByteBuffer.allocate(OfficeZipDirectory.CENTRAL_RECORD_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(OfficeZipDirectory.CENTRAL_NAME_LENGTH_OFFSET, (short) 0xfffe)
        header.putShort(OfficeZipDirectory.CENTRAL_EXTRA_LENGTH_OFFSET, (short) 3)
        header.putShort(OfficeZipDirectory.CENTRAL_COMMENT_LENGTH_OFFSET, (short) 0x8000)

        expect:
        OfficeZipDirectory.centralRecordBytes(header) == OfficeZipDirectory.CENTRAL_RECORD_BYTES + 0xfffe + 3 + 0x8000
    }
}
