package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.NestedHeaderPackages
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.ZipFields
import org.libprunus.file.fixture.ZipImages
import spock.lang.Specification
import spock.lang.TempDir

class OfficeZipEntryBindingSpec extends Specification {
    private static final OfficePackageInspection.Rejected INCONSISTENT = OfficePackageRequestBuilder.rejected(OfficePackageRefusal.INCONSISTENT_ENTRY)
    private static final byte[] PREFIX = [0x50, 0x4b, 0x03, 0x04, 1, 2, 3] as byte[]

    @TempDir Path directory

    private ZipImages.Image image(Map options = [:], Map<String, byte[]> parts = OfficePackageFixtures.wordParts()) {
        ZipImages.build(ZipImages.packageEntries(parts, options))
    }

    private OfficePackageInspection inspect(byte[] bytes, Map options = [:]) {
        OfficePackageRequestBuilder.inspect(directory, bytes, options)
    }

    def "an untouched hand-assembled package is checked with every data descriptor layout"() {
        expect:
        inspect(image([descriptor: layout]).bytes) instanceof OfficePackageInspection.Checked

        where:
        layout << ZipImages.Descriptor.values().toList()
    }

    def "refuses a central record that disagrees with the ZIP reader's view of it"() {
        given:
        def built = image()

        expect:
        inspect(ZipFields.patched(built, 'central', field, value, 1)) == INCONSISTENT

        where:
        field        | value
        'method'     | 1
        'method'     | 12
        'flags'      | 1
        'flags'      | 0x2000
        'flags'      | 0x0040
        'crc'        | 1
        'compressed' | 1
        'size'       | 1
        'localOffset'| 0x7fffffff
    }

    def "refuses flag bits that are not allowed for the compression method of the entry"() {
        given:
        def built = ZipImages.build(ZipImages.packageEntries(OfficePackageFixtures.wordParts(), [method: ZipImages.STORED]))

        expect:
        inspect(ZipFields.patched(built, 'central', 'flags', flags, 1)) == INCONSISTENT

        where:
        flags << [0x0002, 0x0004, 0x0008, 0x0001]
    }

    def "accepts the UTF-8 flag on both stored and deflated entries and the deflate option flags on deflated ones"() {
        expect:
        inspect(image([method: method, extraFlags: flags]).bytes) instanceof OfficePackageInspection.Checked

        where:
        method              | flags
        ZipImages.STORED    | ZipImages.UTF8_FLAG
        ZipImages.DEFLATED  | ZipImages.UTF8_FLAG
        ZipImages.DEFLATED  | 0x0002
        ZipImages.DEFLATED  | 0x0004
        ZipImages.DEFLATED  | 0x0006
    }

    def "refuses a local record that disagrees with its central record"() {
        given:
        def built = image()

        expect:
        inspect(ZipFields.patched(built, 'local', field, value, 1)) == INCONSISTENT

        where:
        field         | value
        'signature'   | 0
        'flags'       | 0x0800
        'method'      | 0
        'crc'         | 1
        'compressed'  | 1
        'size'        | 1
        'nameLength'  | 1
        'extraLength' | 1
        'extraLength' | 60000
    }

    def "a described entry may leave its local checksum and sizes zero but not give them other values"() {
        given:
        def built = image([descriptor: ZipImages.Descriptor.NARROW])

        expect:
        (inspect(ZipFields.patched(built, 'local', field, value, 1)) instanceof OfficePackageInspection.Checked) == accepted

        where:
        field        | value || accepted
        'crc'        | 0     || true
        'compressed' | 0     || true
        'size'       | 0     || true
        'crc'        | 5     || false
        'compressed' | 5     || false
        'size'       | 5     || false
    }

    def "refuses a local name that differs from the central name in any byte"() {
        given:
        def built = image()
        long nameOffset = built.entries[1].localOffset + 30

        expect:
        inspect(ZipFields.patchedAt(built, nameOffset + position, 1, 90)) == INCONSISTENT

        where:
        position << [0, 3, 8]
    }

    def "checks a long name in several buffer lengths against its local copy"() {
        given:
        String longName = 'letters/' + ('n' * 5000) + '.xml'
        def parts = OfficePackageFixtures.wordParts()
        parts[longName] = OfficePackageFixtures.utf8('<x/>')
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(new String(parts['[Content_Types].xml'], 'UTF-8').replace('</Types>',
                "<Override PartName=\"/${longName}\" ContentType=\"application/octet-stream\"/></Types>"))
        def built = image([:], parts)
        long tail = built.entries[3].localOffset + 30 + longName.length() - 1

        expect:
        inspect(built.bytes) instanceof OfficePackageInspection.Checked
        inspect(ZipFields.patchedAt(built, tail, 1, 90)) == INCONSISTENT
        inspect(ZipFields.patchedAt(built, built.entries[3].localOffset + 30 + 4096, 1, 90)) == INCONSISTENT
    }

    def "refuses data that does not start where the local header ends and data that outruns the next record"() {
        given:
        def built = image([trailing: gap])

        expect:
        (inspect(built.bytes) instanceof OfficePackageInspection.Checked) == accepted

        where:
        gap                         || accepted
        new byte[0]                 || true
        new byte[1]                 || false
        new byte[100]               || false
    }

    def "refuses a descriptor gap whose length is not one of the four layouts"() {
        given:
        def built = image([descriptor: ZipImages.Descriptor.NARROW, trailing: new byte[extra]])

        expect:
        (inspect(built.bytes) instanceof OfficePackageInspection.Checked) == accepted

        where:
        extra || accepted
        0     || true
        1     || false
        4     || false
        5     || false
        8     || false
        12    || false
    }

    def "refuses a descriptor that disagrees with the central record in its signature, checksum or sizes"() {
        given:
        def built = image([descriptor: layout])
        long descriptor = built.entries[1].descriptorOffset

        expect:
        inspect(ZipFields.patchedAt(built, descriptor + offset, width, value)) == INCONSISTENT

        where:
        layout                                  | offset | width | value
        ZipImages.Descriptor.NARROW             | 0      | 4     | 1
        ZipImages.Descriptor.NARROW             | 4      | 4     | 1
        ZipImages.Descriptor.NARROW             | 8      | 4     | 1
        ZipImages.Descriptor.SIGNED_NARROW      | 0      | 4     | 1
        ZipImages.Descriptor.SIGNED_NARROW      | 4      | 4     | 1
        ZipImages.Descriptor.SIGNED_NARROW      | 8      | 4     | 1
        ZipImages.Descriptor.SIGNED_NARROW      | 12     | 4     | 1
        ZipImages.Descriptor.ZIP64              | 0      | 4     | 1
        ZipImages.Descriptor.ZIP64              | 4      | 8     | 1
        ZipImages.Descriptor.ZIP64              | 12     | 8     | 1
        ZipImages.Descriptor.ZIP64              | 12     | 8     | 0x04034b50
        ZipImages.Descriptor.SIGNED_ZIP64       | 0      | 4     | 1
        ZipImages.Descriptor.SIGNED_ZIP64       | 4      | 4     | 1
        ZipImages.Descriptor.SIGNED_ZIP64       | 8      | 8     | 1
        ZipImages.Descriptor.SIGNED_ZIP64       | 16     | 8     | 1
        ZipImages.Descriptor.SIGNED_ZIP64       | 16     | 8     | 0x02014b50
    }

    def "refuses a first entry that does not start at the beginning of the file and an empty directory that does not"() {
        expect:
        inspect(ZipImages.build(ZipImages.packageEntries(OfficePackageFixtures.wordParts()), false, '', PREFIX).bytes) == INCONSISTENT
        inspect(ZipImages.build([], false, '', PREFIX).bytes) == INCONSISTENT
        inspect(ZipImages.build([]).bytes) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.FORMAT)
    }

    def "accepts stored entries and refuses a central method that disagrees with the local header"() {
        given:
        def stored = ZipImages.build(ZipImages.packageEntries(OfficePackageFixtures.wordParts(), [method: ZipImages.STORED]))

        expect:
        inspect(stored.bytes) instanceof OfficePackageInspection.Checked
        inspect(ZipFields.patched(stored, 'central', 'method', 12, 2)) == INCONSISTENT
    }

    def "sums the declared sizes against the expanded bound, refusing the first entry that crosses it"() {
        given:
        def built = image()
        long total = built.entries.sum { it.content.length }

        expect:
        inspect(built.bytes, [expanded: total]) instanceof OfficePackageInspection.Checked
        inspect(built.bytes, [expanded: total - 1]) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.EXPANDED_BYTES)
        inspect(built.bytes, [expanded: built.entries[0].content.length - 1]) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.EXPANDED_BYTES)
        inspect(built.bytes, [expanded: 0]) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.EXPANDED_BYTES)
    }

    def "names are resolved through the Unicode path extra field exactly as both readers of the package resolve them"() {
        given:
        byte[] raw = 'letters/old.bin'.bytes
        def parts = OfficePackageFixtures.wordParts()
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(new String(parts['[Content_Types].xml'], 'UTF-8').replace('</Types>',
                '<Default Extension="bin" ContentType="application/octet-stream"/></Types>'))
        def entries = ZipImages.packageEntries(parts)
        def named = ZipImages.entry([rawName: raw, localExtra: local, centralExtra: central], 'letters/old.bin', 'x'.bytes)
        entries << named

        expect:
        (inspect(ZipImages.build(entries).bytes) instanceof OfficePackageInspection.Checked) == accepted

        where:
        local                                                          | central                                                        || accepted
        new byte[0]                                                    | new byte[0]                                                    || true
        ZipImages.unicodePath('letters/old.bin'.bytes, 'letters/new.bin') | ZipImages.unicodePath('letters/old.bin'.bytes, 'letters/new.bin') || true
        new byte[0]                                                    | ZipImages.unicodePath('letters/old.bin'.bytes, 'letters/new.bin') || false
        ZipImages.unicodePath('letters/old.bin'.bytes, 'letters/new.bin') | new byte[0]                                                  || true
        ZipImages.unicodePath('letters/old.bin'.bytes, 'letters/new.bin') | ZipImages.unicodePath('letters/old.bin'.bytes, 'letters/other.bin') || false
        ZipImages.unicodePath('letters/old.bin'.bytes, 'letters/new.bin', 1, 7L) | ZipImages.unicodePath('letters/old.bin'.bytes, 'letters/new.bin', 1, 7L) || true
    }

    def "refuses two entries that share a name once case-folded"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        parts['Letters/Main.xml'] = parts['letters/main.xml']

        expect:
        inspect(image([:], parts).bytes) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.AMBIGUOUS_MEMBER)
    }

    def "a ZIP64 central and local record is bound like an ordinary one"() {
        given:
        def entries = ZipImages.packageEntries(OfficePackageFixtures.wordParts(), [zip64Central: true, zip64Local: true])

        expect:
        inspect(ZipImages.build(entries, true).bytes) instanceof OfficePackageInspection.Checked
    }

    def "a ZIP64 field beside plain central values must repeat them, and a member with no content fits its record exactly"() {
        given:
        def mismatched = ZipImages.packageEntries(OfficePackageFixtures.wordParts())
        mismatched[1].centralExtra = ZipImages.zip64Sizes(mismatched[1].content.length + 1, 5)
        def parts = OfficePackageFixtures.wordParts()
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(new String(parts['[Content_Types].xml'], 'UTF-8').replace('</Types>',
                '<Default Extension="bin" ContentType="application/octet-stream"/></Types>'))
        parts['letters/empty.bin'] = new byte[0]

        expect:
        inspect(ZipImages.build(mismatched).bytes) == INCONSISTENT
        inspect(image([method: ZipImages.STORED], parts).bytes) instanceof OfficePackageInspection.Checked
    }

    def "a package carrying a copy of a part's local record inside another member is checked"() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        byte[] carryingCopy = NestedHeaderPackages.carryingCopy(parts, part)

        when:
        def result = inspect(carryingCopy)

        then:
        result instanceof OfficePackageInspection.Checked

        where:
        part << OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD).keySet().toList()
    }

    def "a central record pointing at a copy of its local record carried inside another member is refused"() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        byte[] pointingAtCopy = NestedHeaderPackages.pointingAtCarriedCopy(parts, part)

        when:
        def result = inspect(pointingAtCopy)

        then:
        result == INCONSISTENT

        where:
        part << OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD).keySet().toList()
    }

    def "a described entry whose central record claims more compressed bytes than its span can hold is refused"() {
        given:
        def built = image([descriptor: ZipImages.Descriptor.NARROW])
        long compressed = built.entries[1].compressedLength

        expect:
        inspect(built.bytes) instanceof OfficePackageInspection.Checked
        inspect(ZipFields.patched(built, 'central', 'compressed', compressed + extra, 1)) == INCONSISTENT

        where:
        extra << [1, 100]
    }

    def "an undescribed entry whose central record claims fewer or more compressed bytes than its span is refused"() {
        given:
        def built = image()
        long compressed = built.entries[1].compressedLength

        expect:
        inspect(ZipFields.patched(built, 'central', 'compressed', compressed + delta, 1)) == INCONSISTENT

        where:
        delta << [-1, 1]
    }
}
