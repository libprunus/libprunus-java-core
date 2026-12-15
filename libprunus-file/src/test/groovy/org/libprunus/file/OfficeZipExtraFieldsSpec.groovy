package org.libprunus.file

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.zip.CRC32
import org.libprunus.file.fixture.OpenedInputs
import org.libprunus.file.fixture.ZipImages
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.TempDir

class OfficeZipExtraFieldsSpec extends Specification {
    private static final OfficePackageInspection.Rejected INCONSISTENT = new OfficePackageInspection.Rejected(OfficePackageRefusal.INCONSISTENT_ENTRY)
    private static final byte[] NAME = 'old.xml'.getBytes(StandardCharsets.UTF_8)

    @TempDir Path directory
    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    private OfficeZipExtraFields.Fields read(OfficeZipExtraFields reader = new OfficeZipExtraFields(), byte[] extra) {
        def file = opened.open(directory, extra.length == 0 ? new byte[1] : extra)
        reader.read(file.input, 0, extra.length)
    }

    private String unicodeNameOf(byte[] extra, byte[] rawName) {
        def reader = new OfficeZipExtraFields()
        reader.unicodeName(read(reader, extra), rawName)
    }

    private static OfficePackageInspection outcome(Closure body) {
        XmlProbe.outcome(body)
    }

    private static byte[] unicode(String name, Long checksum = null, int version = 1) {
        ZipImages.unicodePath(NAME, name, version, checksum)
    }

    def "reads an empty extra area and fields it does not know without recording anything"() {
        given:
        def unknown = ZipImages.extraField(0x9999, [1, 2, 3] as byte[])

        expect:
        outcome { read(new byte[0]) } == null
        outcome { read(unknown) } == null
        outcome { read(ZipImages.concat(unknown, unknown)) } == null
        unicodeNameOf(unknown, NAME) == null
    }

    def "refuses an extra area with a truncated field header or a field running past the area"() {
        expect:
        outcome { read(bytes as byte[]) } == INCONSISTENT

        where:
        bytes << [
            [1],
            [1, 0, 0],
            [1, 0, 2, 0, 9],
            ZipImages.extraField(1, new byte[8]).toList().take(11),
            ZipImages.concat(ZipImages.extraField(0x9999, new byte[0]), [7] as byte[]).toList()
        ]
    }

    def "accepts a field that ends exactly at the end of the area"() {
        expect:
        outcome { read(ZipImages.extraField(0x9999, new byte[5])) } == null
    }

    def "refuses a second ZIP64 field and a second Unicode path field"() {
        expect:
        outcome { read(ZipImages.concat(first, first)) } == INCONSISTENT

        where:
        first << [ZipImages.zip64Sizes(1, 1), unicode('new.xml')]
    }

    def "refuses a Unicode path field that is too short or carries another version"() {
        expect:
        outcome { read(field) } == INCONSISTENT

        where:
        field << [
            ZipImages.extraField(0x7075, [1, 0, 0, 0] as byte[]),
            ZipImages.extraField(0x7075, new byte[0]),
            unicode('new.xml', null, 0),
            unicode('new.xml', null, 2)
        ]
    }

    def "accepts a Unicode path field of exactly the prefix size, naming nothing"() {
        expect:
        unicodeNameOf(unicode(''), NAME) == ''
    }

    def "returns the Unicode path only when its checksum covers the raw name"() {
        expect:
        unicodeNameOf(extra, raw) == expected

        where:
        extra                      | raw                  || expected
        unicode('new.xml')         | NAME                 || 'new.xml'
        unicode('new.xml')         | 'other'.bytes        || null
        unicode('new.xml', 12345L) | NAME                 || null
        new byte[0]                | NAME                 || null
        ZipImages.zip64Sizes(1, 1) | NAME                 || null
    }

    def "refuses a Unicode path that is not UTF-8"() {
        given:
        def crc = new CRC32()
        crc.update(NAME)
        byte[] payload = ZipImages.littleEndianBuffer(7).put((byte) 1).putInt((int) crc.value).put([(byte) 0xff, (byte) 0xfe] as byte[]).array()
        def invalid = ZipImages.extraField(0x7075, payload)

        expect:
        outcome { unicodeNameOf(invalid, NAME) } == INCONSISTENT
    }

    def "decodes UTF-8 and refuses invalid bytes, staying usable after a refusal"() {
        given:
        def fields = new OfficeZipExtraFields()

        expect:
        fields.decode(ByteBuffer.wrap('café'.getBytes(StandardCharsets.UTF_8))) == 'café'
        outcome { fields.decode(ByteBuffer.wrap([(byte) 0xc3, 0x28] as byte[])) } == INCONSISTENT
        fields.decode(ByteBuffer.wrap('ok'.bytes)) == 'ok'
    }

    def "each read returns the fields of its own area and nothing of the previous one"() {
        given:
        def reader = new OfficeZipExtraFields()
        def first = read(reader, unicode('new.xml'))

        when:
        def second = read(reader, new byte[0])

        then:
        verifyAll {
            first.unicodePath() != null
            second.unicodePath() == null
            second.zip64() == null
            reader.unicodeName(second, NAME) == null
        }
    }

    def "reads a longer area after a shorter one, growing its buffer"() {
        given:
        def reader = new OfficeZipExtraFields()
        read(reader, ZipImages.extraField(0x9999, new byte[2]))
        def longer = ZipImages.concat(ZipImages.extraField(0x9999, new byte[40]), unicode('new.xml'))

        expect:
        reader.unicodeName(read(reader, longer), NAME) == 'new.xml'
    }

    def "the ZIP64 field of an area is kept for the size checks and its payload is bounded by the field"() {
        given:
        def fields = read(ZipImages.concat(ZipImages.zip64Sizes(1, 1), ZipImages.extraField(0x9999, new byte[3])))

        expect:
        verifyAll {
            fields.zip64().remaining() == 16
            fields.unicodePath() == null
        }
    }
}
