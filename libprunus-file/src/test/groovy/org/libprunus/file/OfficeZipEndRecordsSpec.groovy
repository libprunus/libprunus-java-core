package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OpenedInputs
import org.libprunus.file.fixture.ZipFields
import org.libprunus.file.fixture.ZipImages
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

class OfficeZipEndRecordsSpec extends Specification {
    private static final int MEMBER_COUNT = 3
    private static final int LOCATOR_ROOM = 20
    private static final String FOUND = 'FOUND'
    private static final String REFUSED = 'INCONSISTENT_ENTRY'
    private static final int PLACEHOLDER_SHORT = 0xffff
    private static final long PLACEHOLDER_INT = 0xffffffffL
    private static final int SCAN_WINDOW_BOUNDARY_COMMENT_START = 4090
    private static final int SCAN_WINDOW_BOUNDARY_COMMENT_END = 4125

    @Shared private ZipImages.Image ordinary = image(false)
    @Shared private ZipImages.Image extended = image(true)

    @TempDir Path directory
    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    private static ZipImages.Image image(boolean zip64) {
        ZipImages.build(ZipImages.packageEntries(OfficePackageFixtures.wordParts()), zip64)
    }

    private static byte[] withComment(ZipImages.Image built, byte[] comment) {
        ZipImages.concat(ZipFields.patched(built, 'end', 'commentLength', comment.length), comment)
    }

    private OfficeZipEndRecords.Validated find(byte[] bytes) {
        def file = opened.open(directory, bytes)
        OfficeZipEndRecords.find(file.input, file.budget)
    }

    private String verdictOf(byte[] bytes) {
        try {
            find(bytes)
            FOUND
        } catch (OfficePackageAbort stopped) {
            ((OfficePackageInspection.Rejected) stopped.result()).reason().name()
        }
    }

    def "finds the directory of an ordinary and of a ZIP64 archive and the offset of the end record that selects it"() {
        given:
        def built = zip64 ? extended : ordinary

        expect:
        find(built.bytes) == new OfficeZipEndRecords.Validated(
                new OfficeZipDirectory(built.directoryStart, zip64 ? built.zip64Record : built.endRecord, MEMBER_COUNT),
                built.endRecord)

        where:
        zip64 << [false, true]
    }

    def "refuses input without an end record as inconsistent"() {
        expect:
        verdictOf(bytes) == REFUSED

        where:
        bytes << [new byte[10], new byte[22], new byte[9000], new byte[70000]]
    }

    def "refuses an ordinary end record whose fields disagree with its directory"() {
        expect:
        verdictOf(ZipFields.patched(ordinary, 'end', field, value)) == REFUSED

        where:
        field           | value
        'disk'          | 1
        'directoryDisk' | 1
        'diskMembers'   | 2
        'members'       | 2
        'size'          | 1
        'start'         | 1
        'commentLength' | 1
    }

    def "refuses an ordinary end record declaring more members than the directory holds"() {
        given:
        def built = ZipFields.applied(ZipFields.applied(ordinary, 'end', 'members', 4), 'end', 'diskMembers', 4)

        expect:
        verdictOf(built.bytes) == REFUSED
    }

    def "an ordinary end record in a ZIP64 archive must agree with the extended record wherever it is not a placeholder"() {
        expect:
        verdictOf(ZipFields.patched(extended, 'end', field, value)) == verdict

        where:
        field           | value             || verdict
        'disk'          | 0                 || FOUND
        'disk'          | PLACEHOLDER_SHORT || FOUND
        'disk'          | 1                 || REFUSED
        'directoryDisk' | 0                 || FOUND
        'directoryDisk' | PLACEHOLDER_SHORT || FOUND
        'directoryDisk' | 1                 || REFUSED
        'diskMembers'   | MEMBER_COUNT      || FOUND
        'diskMembers'   | PLACEHOLDER_SHORT || FOUND
        'diskMembers'   | 2                 || REFUSED
        'members'       | MEMBER_COUNT      || FOUND
        'members'       | PLACEHOLDER_SHORT || FOUND
        'members'       | 2                 || REFUSED
        'size'          | PLACEHOLDER_INT   || FOUND
        'size'          | 1                 || REFUSED
        'start'         | PLACEHOLDER_INT   || FOUND
        'start'         | 1                 || REFUSED
    }

    def "refuses a ZIP64 archive whose locator or extended record is inconsistent"() {
        expect:
        verdictOf(ZipFields.patched(extended, scope, field, value)) == REFUSED

        where:
        scope      | field           | value
        'locator'  | 'signature'     | 0
        'locator'  | 'disk'          | 1
        'locator'  | 'disks'         | 2
        'locator'  | 'record'        | -1
        'locator'  | 'record'        | 0x7fffffffL
        'locator'  | 'record'        | 99999
        'extended' | 'signature'     | 0
        'extended' | 'length'        | 1
        'extended' | 'length'        | 43
        'extended' | 'disk'          | 1
        'extended' | 'directoryDisk' | 1
        'extended' | 'diskMembers'   | 2
        'extended' | 'members'       | 2
        'extended' | 'members'       | -1
        'extended' | 'size'          | 1
        'extended' | 'start'         | 1
    }

    def "a ZIP64 end record states the size of the directory it selects"() {
        given:
        long size = extended.zip64Record - extended.directoryStart

        expect:
        verdictOf(ZipFields.patched(extended, 'end', 'size', size)) == FOUND
        verdictOf(ZipFields.patched(extended, 'end', 'size', size + 1)) == REFUSED
        verdictOf(ZipFields.patched(extended, 'end', 'size', size - 1)) == REFUSED
    }

    def "a locator that is not preceded by room for it is ignored and an ordinary end record at the start of the input is read"() {
        given:
        def built = ZipImages.build([])

        expect:
        find(built.bytes).directory() == new OfficeZipDirectory(0, 0, 0)
    }

    def "an empty ZIP64 archive is accepted"() {
        given:
        def built = ZipImages.build([], true)

        expect:
        find(built.bytes).directory() == new OfficeZipDirectory(0, built.zip64Record, 0)
    }

    def "an ordinary end record with less than a locator's room before it is not searched for a locator"() {
        given:
        def junk = ZipImages.littleEndianBuffer(LOCATOR_ROOM - 1)
        junk.putInt(0x07064b50).putInt(0).putLong(0)
        def built = ZipImages.build([])
        def bytes = ZipImages.concat(junk.array(), built.bytes)
        def image = new ZipImages.Image(bytes: bytes, endRecord: LOCATOR_ROOM - 1)

        expect:
        find(ZipFields.patched(ZipFields.applied(image, 'end', 'start', LOCATOR_ROOM - 1), 'end', 'size', 0)).directory() ==
                new OfficeZipDirectory(LOCATOR_ROOM - 1, LOCATOR_ROOM - 1, 0)
    }

    def "a locator signature that starts at the very first byte before the end record is honoured and refused when it points nowhere"() {
        given:
        def junk = ZipImages.littleEndianBuffer(LOCATOR_ROOM)
        junk.putInt(0x07064b50).putInt(0).putLong(0).putInt(1)
        def built = ZipImages.build([])
        def bytes = ZipImages.concat(junk.array(), built.bytes)
        def image = new ZipImages.Image(bytes: bytes, endRecord: LOCATOR_ROOM)

        expect:
        verdictOf(ZipFields.patched(ZipFields.applied(image, 'end', 'start', LOCATOR_ROOM), 'end', 'size', 0)) == REFUSED
    }

    def "finds the end record behind a comment that spans several scan windows and one that is the longest a ZIP can declare"() {
        given:
        byte[] bytes = withComment(ordinary, OfficePackageFixtures.utf8('x' * commentLength))

        expect:
        find(bytes).directory().members() == MEMBER_COUNT

        where:
        commentLength << [9000, 65535]
    }

    def "refuses an end record whose comment would have to be longer than a ZIP can declare"() {
        given:
        byte[] beyond = withComment(ordinary, OfficePackageFixtures.utf8('z' * 65535))

        expect:
        verdictOf(ZipImages.concat(beyond, new byte[10])) == REFUSED
    }

    def "finds an end record that straddles the boundary of the scan windows"() {
        given:
        byte[] bytes = withComment(ordinary, OfficePackageFixtures.utf8('c' * commentLength))

        expect:
        find(bytes).directory().members() == MEMBER_COUNT

        where:
        commentLength << (SCAN_WINDOW_BOUNDARY_COMMENT_START..SCAN_WINDOW_BOUNDARY_COMMENT_END).toList() + [8190, 8191, 8192, 8193]
    }

    def "skips an end record signature inside the comment and takes the real end record"() {
        given:
        byte[] bytes = withComment(ordinary, OfficePackageFixtures.utf8(('x' * 10) + 'PK\u0005\u0006' + ('y' * 100)))

        expect:
        find(bytes) == new OfficeZipEndRecords.Validated(
                new OfficeZipDirectory(ordinary.directoryStart, ordinary.endRecord, MEMBER_COUNT), ordinary.endRecord)
    }

    private static final int FAKE_RECORD_BYTES = 22
    private static final int FAKE_LOCATOR_BYTES = 20
    private static final int FAKE_EXTENDED_BYTES = 56

    private byte[] withFakeEnd(ZipImages.Image built, boolean zip64, long recordOffsetShift, int extendedSignature,
            long start, long size) {
        int prefix = zip64 ? FAKE_EXTENDED_BYTES + FAKE_LOCATOR_BYTES : 0
        int commentLength = prefix + FAKE_RECORD_BYTES
        long base = built.bytes.length
        long fake = base + prefix
        def buffer = ZipImages.littleEndianBuffer(commentLength)
        if (zip64) {
            buffer.position(0)
            buffer.putInt(extendedSignature).putLong(44).putShort((short) 45).putShort((short) 45).putInt(0).putInt(0)
            buffer.putLong(3).putLong(3).putLong(0).putLong(start)
            buffer.putInt(0x07064b50).putInt(0).putLong(base + recordOffsetShift).putInt(1)
        }
        buffer.position(prefix)
        buffer.putInt(0x06054b50).putShort((short) 0).putShort((short) 0).putShort((short) 3).putShort((short) 3)
        buffer.putInt((int) (zip64 ? 0 : size)).putInt((int) (zip64 ? 0 : start)).putShort((short) 1)
        byte[] bytes = withComment(built, buffer.array())
        assert fake + FAKE_RECORD_BYTES == bytes.length
        bytes
    }

    def "an accepted earlier end record is refused when the last end record signature would select other central entries"() {
        given:
        def built = ordinary
        long fake = built.endRecord + 22
        long second = built.entries[1].centralOffset
        long size = sizeFrom == 'second' ? fake - second : sizeFrom == 'real' ? fake - built.directoryStart : sizeFrom == 'zero' ? 0 : fake
        long start = startAt == 'second' ? second : startAt == 'real' ? built.directoryStart : startAt == 'zero' ? 0 :
                startAt == 'beyond' ? 0xfffffff0L : 0

        expect:
        verdictOf(withFakeEnd(built, false, 0, 0, start, size)) == verdict

        where:
        sizeFrom | startAt  || verdict
        'second' | 'second' || REFUSED
        'real'   | 'real'   || FOUND
        'zero'   | 'zero'   || FOUND
        'second' | 'zero'   || REFUSED
        'second' | 'beyond' || FOUND
    }

    def "a relative start with a preamble selects the entries it lands on"() {
        given:
        def built = ordinary
        long fake = built.endRecord + 22
        long second = built.entries[1].centralOffset

        expect:
        verdictOf(withFakeEnd(built, false, 0, 0, 0, fake - second)) == REFUSED
        verdictOf(withFakeEnd(built, false, 0, 0, 0, fake - built.directoryStart)) == REFUSED
    }

    def "a last end record signature behind a ZIP64 locator selects through its extended record"() {
        given:
        def built = ordinary
        long second = built.entries[1].centralOffset
        long start = startAt == 'second' ? second : startAt == 'real' ? built.directoryStart : 0xfffffff0L

        expect:
        verdictOf(withFakeEnd(built, true, shift, signature, start, 0)) == verdict

        where:
        shift  | signature  | startAt  || verdict
        0      | 0x06064b50 | 'second' || REFUSED
        0      | 0x06064b50 | 'real'   || FOUND
        0      | 0x06064b50 | 'beyond' || FOUND
        0      | 0          | 'second' || FOUND
        100000 | 0x06064b50 | 'second' || FOUND
        -1     | 0x06064b50 | 'second' || FOUND
    }
}
