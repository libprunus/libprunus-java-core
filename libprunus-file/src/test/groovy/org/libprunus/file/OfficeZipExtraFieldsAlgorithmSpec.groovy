package org.libprunus.file

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import org.apache.commons.compress.archivers.zip.GeneralPurposeBit
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.libprunus.file.fixture.OpenedInputs
import org.libprunus.file.fixture.ZipImages
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.TempDir

class OfficeZipExtraFieldsAlgorithmSpec extends Specification {
    private static final long MAX = 0xffffffffL
    private static final int SHORT_MAX = 0xffff
    private static final long SIZE = 5
    private static final long COMPRESSED = 3
    private static final long OFFSET = 100
    private static final OfficePackageInspection.Rejected INCONSISTENT = new OfficePackageInspection.Rejected(OfficePackageRefusal.INCONSISTENT_ENTRY)

    @TempDir Path directory
    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    private static byte[] zip64Field(List values) {
        def buffer = ByteBuffer.allocate(values.sum { it instanceof Long ? 8 : 4 } ?: 0).order(ByteOrder.LITTLE_ENDIAN)
        values.each { value -> if (value instanceof Long) buffer.putLong(value) else buffer.putInt((int) value) }
        ZipImages.extraField(1, buffer.array())
    }

    private OfficeZipExtraFields.Fields fieldsOf(byte[] extra) {
        def file = opened.open(directory, extra.length == 0 ? new byte[1] : extra)
        new OfficeZipExtraFields().read(file.input, 0, extra.length)
    }

    private static ZipArchiveEntry entry(boolean described = false, long disk = 0) {
        def entry = new ZipArchiveEntry('a.xml')
        entry.size = SIZE
        entry.compressedSize = COMPRESSED
        entry.localHeaderOffset = OFFSET
        entry.diskNumberStart = disk
        entry.rawFlag = described ? 0x0008 : 0
        entry.generalPurposeBit = GeneralPurposeBit.parse([(byte) (described ? 0x08 : 0), 0] as byte[], 0)
        entry
    }

    private static ByteBuffer central(long size, long compressed, long local, int disk) {
        def header = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(24, (int) size).putInt(20, (int) compressed).putInt(42, (int) local).putShort(34, (short) disk)
        header
    }

    private static ByteBuffer local(long size, long compressed) {
        def header = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(22, (int) size).putInt(18, (int) compressed)
        header
    }

    def "central sizes are taken from the header when no placeholder is present and the ZIP64 field is empty or absent"() {
        expect:
        (XmlProbe.outcome { fieldsOf(extra).verifyCentralSizes(central(size, compressed, local, disk), entry()) } == null) == accepted

        where:
        extra          | size | compressed | local  | disk || accepted
        new byte[0]    | 5    | 3          | 100    | 0    || true
        new byte[0]    | 6    | 3          | 100    | 0    || false
        new byte[0]    | 5    | 4          | 100    | 0    || false
        new byte[0]    | 5    | 3          | 101    | 0    || false
        new byte[0]    | 5    | 3          | 100    | 1    || false
        zip64Field([]) | 5    | 3          | 100    | 0    || true
        zip64Field([]) | 6    | 3          | 100    | 0    || false
    }

    def "a placeholder is replaced by the next ZIP64 value, in size, compressed, offset, disk order, and every value must be consumed"() {
        expect:
        (XmlProbe.outcome { fieldsOf(extra).verifyCentralSizes(central(size, compressed, local, disk), entry()) } == null) == accepted

        where:
        extra                         | size | compressed | local  | disk      || accepted
        zip64Field([5L])              | MAX  | 3          | 100    | 0         || true
        zip64Field([6L])              | MAX  | 3          | 100    | 0         || false
        zip64Field([-1L])             | MAX  | 3          | 100    | 0         || false
        zip64Field([5L, 9L])          | MAX  | 3          | 100    | 0         || false
        new byte[0]                   | MAX  | 3          | 100    | 0         || false
        zip64Field([7])               | MAX  | 3          | 100    | 0         || false
        zip64Field([3L])              | 5    | MAX        | 100    | 0         || true
        zip64Field([4L])              | 5    | MAX        | 100    | 0         || false
        zip64Field([100L])            | 5    | 3          | MAX    | 0         || true
        zip64Field([101L])            | 5    | 3          | MAX    | 0         || false
        zip64Field([5L, 3L, 100L])    | MAX  | MAX        | MAX    | 0         || true
        zip64Field([5L, 3L, 100L, 0]) | MAX  | MAX        | MAX    | SHORT_MAX || true
        zip64Field([5L, 3L, 100L, 7]) | MAX  | MAX        | MAX    | SHORT_MAX || false
        zip64Field([0])               | 5    | 3          | 100    | SHORT_MAX || true
        zip64Field([])                | 5    | 3          | 100    | SHORT_MAX || false
        zip64Field([3L, 100L])        | 5    | MAX        | MAX    | 0         || true
        zip64Field([5L, 100L])        | MAX  | 3          | MAX    | 0         || true
    }

    def "a ZIP64 field beside plain header values must repeat them in one of the three layouts"() {
        expect:
        (XmlProbe.outcome { fieldsOf(extra).verifyCentralSizes(central(5, 3, 100, 0), entry()) } == null) == accepted

        where:
        extra                            || accepted
        zip64Field([5L, 3L])             || true
        zip64Field([6L, 3L])             || false
        zip64Field([5L, 4L])             || false
        zip64Field([5L, 3L, 100L])       || true
        zip64Field([5L, 3L, 101L])       || false
        zip64Field([5L, 3L, 100L, 0])    || true
        zip64Field([5L, 3L, 100L, 1])    || false
        zip64Field([5L])                 || false
        zip64Field([5L, 3L, 100L, 0, 0]) || false
        zip64Field([5L, 3L, 100L, 0L])   || false
    }

    def "the entry itself must agree with the header"() {
        given:
        def changed = entry()
        switch (change) {
            case Change.SIZE -> changed.size = 6
            case Change.COMPRESSED_SIZE -> changed.compressedSize = 4
            case Change.LOCAL_HEADER_OFFSET -> changed.localHeaderOffset = 101
        }

        expect:
        XmlProbe.outcome { fieldsOf(new byte[0]).verifyCentralSizes(central(5, 3, 100, 0), changed) } == INCONSISTENT

        where:
        change << Change.values().toList()
    }

    enum Change { SIZE, COMPRESSED_SIZE, LOCAL_HEADER_OFFSET }

    def "local sizes are taken from the header unless the entry is described by a data descriptor"() {
        expect:
        (XmlProbe.outcome { fieldsOf(new byte[0]).verifyLocalSizes(local(size, compressed), entry(described)) } == null) == accepted

        where:
        size | compressed | described || accepted
        5    | 3          | false     || true
        6    | 3          | false     || false
        5    | 4          | false     || false
        0    | 0          | false     || false
        5    | 0          | false     || false
        0    | 3          | false     || false
        MAX  | 3          | false     || false
        5    | MAX        | false     || false
        MAX  | 3          | true      || false
        0    | 0          | true      || true
        0    | 3          | true      || true
        5    | 0          | true      || true
        5    | 3          | true      || true
        6    | 3          | true      || false
        5    | 4          | true      || false
        6    | 0          | true      || false
        0    | 4          | true      || false
    }

    def "a local ZIP64 field must hold exactly the size and compressed size and agree with the header and the entry"() {
        expect:
        (XmlProbe.outcome { fieldsOf(extra).verifyLocalSizes(local(size, compressed), entry(described)) } == null) == accepted

        where:
        extra                      | size | compressed | described || accepted
        zip64Field([5L, 3L])       | 5    | 3          | false     || true
        zip64Field([5L, 3L])       | MAX  | MAX        | false     || true
        zip64Field([5L, 3L])       | MAX  | 3          | false     || true
        zip64Field([5L, 3L])       | 5    | MAX        | false     || true
        zip64Field([5L, 3L])       | 6    | 3          | false     || false
        zip64Field([5L, 3L])       | 5    | 4          | false     || false
        zip64Field([5L, 3L])       | 0    | 3          | false     || false
        zip64Field([5L, 3L])       | 5    | 0          | false     || false
        zip64Field([5L, 3L])       | 0    | 0          | true      || true
        zip64Field([5L, 3L])       | 0    | 3          | true      || true
        zip64Field([5L, 3L])       | 5    | 0          | true      || true
        zip64Field([0L, 0L])       | 0    | 0          | true      || true
        zip64Field([0L, 0L])       | MAX  | MAX        | true      || true
        zip64Field([0L, 3L])       | 0    | 3          | true      || true
        zip64Field([5L, 0L])       | 5    | 0          | true      || true
        zip64Field([0L, 0L])       | 0    | 0          | false     || false
        zip64Field([0L, 3L])       | 0    | 3          | false     || false
        zip64Field([5L, 0L])       | 5    | 0          | false     || false
        zip64Field([6L, 3L])       | 6    | 3          | true      || false
        zip64Field([5L, 4L])       | 5    | 4          | true      || false
        zip64Field([5L, 3L, 100L]) | 5    | 3          | false     || false
        zip64Field([5L])           | 5    | 3          | false     || false
        zip64Field([])             | 5    | 3          | false     || true
        zip64Field([])             | MAX  | 3          | false     || false
        zip64Field([5L, 3L])       | 7    | 3          | true      || false
        zip64Field([5L, 3L])       | 5    | 7          | true      || false
    }

    def "a placeholder size without a ZIP64 field is refused even when the entry really is that large"() {
        given:
        def large = entry()
        large.size = MAX
        def hugeCompressed = entry()
        hugeCompressed.compressedSize = MAX

        expect:
        XmlProbe.outcome { fieldsOf(new byte[0]).verifyLocalSizes(local(MAX, COMPRESSED), large) } == INCONSISTENT
        XmlProbe.outcome { fieldsOf(new byte[0]).verifyLocalSizes(local(SIZE, MAX), hugeCompressed) } == INCONSISTENT
    }
}
