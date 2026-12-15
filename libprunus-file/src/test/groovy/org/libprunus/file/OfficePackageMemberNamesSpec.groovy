package org.libprunus.file

import org.apache.commons.compress.archivers.zip.GeneralPurposeBit
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import spock.lang.Specification

class OfficePackageMemberNamesSpec extends Specification {
    private static OfficeZipMember entry(String name) {
        def entry = new ZipArchiveEntry(name)
        entry.method = java.util.zip.ZipEntry.STORED
        OfficeZipMember.supported(entry, new GeneralPurposeBit(), new byte[Short.BYTES])
    }

    private static OfficeZipMember directory(String name, Map overrides = [:]) {
        def entry = new ZipArchiveEntry(name)
        entry.method = overrides.method ?: java.util.zip.ZipEntry.STORED
        entry.size = overrides.size ?: 0L
        entry.compressedSize = overrides.compressedSize ?: 0L
        entry.crc = overrides.crc ?: 0L
        OfficeZipMember.supported(entry, new GeneralPurposeBit(), new byte[Short.BYTES])
    }

    private static OfficePackageRefusal refusalOf(Closure body) {
        try {
            body.call()
            null
        } catch (OfficePackageAbort stopped) {
            ((OfficePackageInspection.Rejected) stopped.result()).reason()
        }
    }

    def "finds a member by the normalized key of its effective name"() {
        given:
        def names = new OfficePackageMemberNames()
        def first = entry('letters/Main.xml')
        names.add(first, 'letters/Main.xml')

        expect:
        names.find('letters/main.xml').is(first)
        names.find('letters/other.xml') == null
    }

    def "refuses a second member whose effective name collides, even in case"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(entry('letters/main.xml'), 'letters/main.xml')

        when:
        names.add(entry('letters/MAIN.xml'), 'letters/MAIN.xml')

        then:
        OfficePackageAbort stopped = thrown()
        stopped.result() == new OfficePackageInspection.Rejected(OfficePackageRefusal.AMBIGUOUS_MEMBER)
    }

    def "registers the raw name key too but never finds a member through it"() {
        given:
        def names = new OfficePackageMemberNames()
        def renamed = entry('new.xml')
        names.add(renamed, 'old.xml')

        expect:
        names.find('new.xml').is(renamed)
        names.find('old.xml') == null
    }

    def "refuses a member whose raw name key is already held by another member"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(entry('old.xml'), 'old.xml')

        expect:
        refusalOf { names.add(entry('new.xml'), 'old.xml') } == OfficePackageRefusal.AMBIGUOUS_MEMBER
    }

    def "refuses a member whose effective name is not a valid part name"() {
        expect:
        refusalOf { new OfficePackageMemberNames().add(entry('/absolute.xml'), 'ok.xml') } == OfficePackageRefusal.AMBIGUOUS_MEMBER
        refusalOf { new OfficePackageMemberNames().add(entry('ok.xml'), '/absolute.xml') } == OfficePackageRefusal.AMBIGUOUS_MEMBER
    }

    def "a refused member leaves no trace, so its names stay free for a later one"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(entry('old.xml'), 'old.xml')

        when:
        refusalOf { names.add(entry('new.xml'), 'old.xml') }
        names.add(entry('new.xml'), 'new.xml')

        then:
        names.find('new.xml') != null
        names.inCentralOrder()*.key == ['old.xml', 'new.xml']
    }

    def "the content types member is the one whose raw and effective names are exactly the fixed spelling"() {
        given:
        def names = new OfficePackageMemberNames()
        def types = entry('[Content_Types].xml')
        names.add(types, '[Content_Types].xml')

        expect:
        names.contentTypes().is(types)
        names.find('[content_types].xml').is(types)
    }

    def "a content types member under another spelling or with a differing raw name is not the content types member"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(entry(effective), raw)

        expect:
        names.contentTypes() == null
        names.find('[content_types].xml') != null

        where:
        effective              | raw
        '[CONTENT_TYPES].XML'  | '[CONTENT_TYPES].XML'
        '[Content_Types].xml'  | '[CONTENT_TYPES].XML'
        '[CONTENT_TYPES].XML'  | '[Content_Types].xml'
    }

    def "keeps members in the order they were added"() {
        given:
        def names = new OfficePackageMemberNames()
        ['c.xml', 'a.xml', 'b.xml'].each { names.add(entry(it), it) }

        expect:
        names.inCentralOrder()*.key == ['c.xml', 'a.xml', 'b.xml']
    }

    def "a raw name that differs from the effective name keeps the raw name reserved against later members"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(entry('new.xml'), 'old.xml')

        expect:
        refusalOf { names.add(entry('old.xml'), 'old.xml') } == OfficePackageRefusal.AMBIGUOUS_MEMBER
    }

    def "an effective name already held is refused even when the raw name differs and is free"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(entry('taken.xml'), 'taken.xml')

        expect:
        refusalOf { names.add(entry('taken.xml'), 'free.xml') } == OfficePackageRefusal.AMBIGUOUS_MEMBER
        names.find('free.xml') == null
    }

    def "a directory entry is skipped as a member and refused when its raw and effective names disagree on being a directory"() {
        given:
        def names = new OfficePackageMemberNames()

        expect:
        refusalOf { names.add(directory(effective), raw) } == OfficePackageRefusal.INCONSISTENT_ENTRY
        names.inCentralOrder().isEmpty()

        where:
        raw     | effective
        'a'     | 'a/'
        'a/'    | 'a'
        'a/b'   | 'a/b/'
        'a/b/'  | 'a/b'
    }

    def "a directory entry is never a member and a plain one is accepted"() {
        given:
        def names = new OfficePackageMemberNames()

        when:
        names.add(directory('drawings/'), 'drawings/')

        then:
        verifyAll {
            names.inCentralOrder().isEmpty()
            names.find('drawings') == null
            refusalOf { names.add(entry('letters/main.xml'), 'letters/main.xml') } == null
        }
    }

    def "a directory entry with content, a compression, a size or a checksum is refused"() {
        expect:
        refusalOf { new OfficePackageMemberNames().add(directory('drawings/', overrides), 'drawings/') } == OfficePackageRefusal.INCONSISTENT_ENTRY

        where:
        overrides << [[method: java.util.zip.ZipEntry.DEFLATED], [size: 1L], [compressedSize: 1L], [crc: 1L]]
    }

    def "a directory entry before a part of the same name, folded in ASCII case, refuses that part as inconsistent"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(directory('Word/'), 'Word/')

        expect:
        refusalOf { names.add(entry(partName), partName) } == expected
        names.find('word') == null

        where:
        partName   || expected
        'word'     || OfficePackageRefusal.INCONSISTENT_ENTRY
        'WORD'     || OfficePackageRefusal.INCONSISTENT_ENTRY
        'word/x.xml' || null
        'words'    || null
    }

    def "a directory entry after a part of the same name, folded in ASCII case, is refused as inconsistent"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(entry('word'), 'word')

        expect:
        refusalOf { names.add(directory('Word/'), 'Word/') } == OfficePackageRefusal.INCONSISTENT_ENTRY
    }

    def "a directory entry after a part registered only through its raw name is refused as inconsistent"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(entry('new.xml'), 'old.xml')

        expect:
        refusalOf { names.add(directory('old.xml/'), 'old.xml/') } == OfficePackageRefusal.INCONSISTENT_ENTRY
    }

    def "a directory entry whose raw and effective names differ reserves both names against later parts"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(directory(effective), raw)

        expect:
        refusalOf { names.add(entry(partName), partName) } == expected

        where:
        raw      | effective | partName || expected
        'old/'   | 'new/'    | 'new'    || OfficePackageRefusal.INCONSISTENT_ENTRY
        'old/'   | 'new/'    | 'old'    || OfficePackageRefusal.INCONSISTENT_ENTRY
        'old/'   | 'new/'    | 'other'  || null
        'a/b/'   | 'a/c/'    | 'a/c'    || OfficePackageRefusal.INCONSISTENT_ENTRY
        'a/b/'   | 'a/c/'    | 'a/b'    || OfficePackageRefusal.INCONSISTENT_ENTRY
        'a/b/'   | 'a/c/'    | 'a/d'    || null
    }

    def "a directory entry whose effective name is a part already held is refused, though its raw name is free"() {
        given:
        def names = new OfficePackageMemberNames()
        names.add(entry('new'), 'new')

        expect:
        refusalOf { names.add(directory('new/'), 'old/') } == OfficePackageRefusal.INCONSISTENT_ENTRY
    }
}
