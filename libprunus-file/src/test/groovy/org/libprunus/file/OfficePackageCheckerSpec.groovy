package org.libprunus.file

import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.file.fixture.CheckedPackage
import org.libprunus.file.fixture.CompoundPackages
import org.libprunus.file.fixture.OfficeCandidateFixtures
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.ZipFields
import org.libprunus.file.fixture.ZipImages
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageCheckerSpec extends Specification {
    private static final byte[] CHECKED = CheckedPackage.bytes()
    private static final int MEMBER_COUNT = CheckedPackage.parts().size()
    private static final int PART_COUNT = CheckedPackage.parts().keySet().count { !it.endsWith('.rels') && it != '[Content_Types].xml' }
    private static final int MINIMUM_POLLS = 1 + MEMBER_COUNT + PART_COUNT
    private static final int TRUNCATED_COMPOUND_LENGTH = 600
    private static final int PAST_DIRECTORY_START = 100
    private static final int BLOB_ENTRY_INDEX = 3
    private static final int MAIN_PART_ENTRY_INDEX = 2
    private static final int CORRUPTED_OFFSET_IN_DATA = 5
    private static final byte CORRUPT_BYTE = 0x7a
    private static final int POLL_BOUND = 1_000_000
    private static final int POLL_BEFORE_ANY_WORK = 0
    private static final int POLL_AFTER_COMPOUND_INSPECTION = 1
    private static final int LIMIT_AT_COUNT = MEMBER_COUNT
    private static final int LIMIT_ONE_SHORT = MEMBER_COUNT - 1

    @TempDir Path directory

    private static OfficePackageInspection.Rejected rejected(OfficePackageRefusal reason) {
        OfficePackageRequestBuilder.rejected(reason)
    }

    private OfficePackageInspection inspect(byte[] bytes, Map options = [:]) {
        OfficePackageRequestBuilder.inspect(directory, bytes, options)
    }

    private static Map<String, byte[]> withContentTypes(Map<String, byte[]> parts, String from, String to) {
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(new String(parts['[Content_Types].xml'], StandardCharsets.UTF_8).replace(from, to))
        parts
    }

    def "checks a well formed package of the detector's kind"() {
        expect:
        inspect(CHECKED) instanceof OfficePackageInspection.Checked
    }

    def "refuses input too short for a signature or starting with an unknown one as not a package"() {
        expect:
        inspect(bytes) == rejected(OfficePackageRefusal.FORMAT)

        where:
        bytes << [new byte[0], new byte[3], 'text'.bytes, new byte[40], [0x50, 0x4b, 0x03, 0x05] as byte[]]
    }

    def "classifies a compound file as encrypted only when it carries the encryption markers"() {
        expect:
        inspect(OfficeFileFixtures.compound(3, true, protection)) == rejected(refusal)

        where:
        protection                                        || refusal
        OfficeFileFixtures.Protection.PASSWORD            || OfficePackageRefusal.ENCRYPTED
        OfficeFileFixtures.Protection.CERTIFICATE         || OfficePackageRefusal.ENCRYPTED
        OfficeFileFixtures.Protection.RIGHTS_MANAGED      || OfficePackageRefusal.ENCRYPTED
        OfficeFileFixtures.Protection.MARKER_ONLY         || OfficePackageRefusal.ENCRYPTED
    }

    def "a compound file without an encrypted package stream is no package and not encrypted"() {
        expect:
        inspect(CompoundPackages.withoutEncryptedPackage()) == rejected(OfficePackageRefusal.FORMAT)
    }

    def "a compound file holding two encrypted package streams is no package and not encrypted"() {
        expect:
        inspect(CompoundPackages.withTwoEncryptedPackages()) == rejected(OfficePackageRefusal.FORMAT)
    }

    def "a damaged compound file is not a package"() {
        given:
        byte[] truncated = Arrays.copyOf(OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD), TRUNCATED_COMPOUND_LENGTH)

        expect:
        inspect(truncated) == rejected(OfficePackageRefusal.FORMAT)
    }

    def "an end record alone is a package without content types"() {
        expect:
        inspect(ZipImages.build([]).bytes) == rejected(OfficePackageRefusal.FORMAT)
    }

    def "refuses a package whose central directory cannot be opened by the ZIP reader"() {
        given:
        def built = ZipImages.build(ZipImages.packageEntries(OfficePackageFixtures.wordParts()))

        expect:
        inspect(ZipFields.patched(built, 'central', 'localOffset', built.directoryStart + PAST_DIRECTORY_START, 1)) == rejected(OfficePackageRefusal.INCONSISTENT_ENTRY)
    }

    def "refuses a package missing its content types or its root relationships"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        parts.remove(removed)

        expect:
        inspect(OfficePackageFixtures.zip(parts)) == rejected(refusal)

        where:
        removed                  || refusal
        '[Content_Types].xml'    || OfficePackageRefusal.FORMAT
        '_rels/.rels'            || OfficePackageRefusal.RELATIONSHIPS_UNREADABLE
    }

    def "the main document must carry the content type of the detector's kind"() {
        given:
        def parts = withContentTypes(OfficePackageFixtures.wordParts(), 'wordprocessingml.document.main+xml', 'wordprocessingml.template.main+xml')

        expect:
        inspect(OfficePackageFixtures.zip(parts)) == rejected(OfficePackageRefusal.FORMAT)
    }

    def "the detector kind decides which main document is accepted"() {
        expect:
        inspect(CHECKED, [kind: kind]) == outcome

        where:
        kind                                       || outcome
        OfficeFileDetector.Kind.SPREADSHEET        || rejected(OfficePackageRefusal.FORMAT)
        OfficeFileDetector.Kind.PRESENTATION       || rejected(OfficePackageRefusal.FORMAT)
    }

    def "every kind accepts its own package and refuses the others"() {
        given:
        def bytes = OfficePackageFixtures.zip(new LinkedHashMap<String, byte[]>(OfficeFileFixtures.parts(format)))

        expect:
        OfficePackageRequestBuilder.verdict(inspect(bytes, [kind: kind])) == verdict

        where:
        [format, kind] << [OfficeFileFixtures.Format.values().toList(), OfficeFileDetector.Kind.values().toList()].combinations()
        verdict = format.name() == kind.name() ? 'CHECKED' : 'FORMAT'
    }

    def "the main document root must be the kind's root element in one of the kind's namespaces"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        parts['letters/main.xml'] = OfficePackageFixtures.utf8(xml)

        expect:
        OfficePackageRequestBuilder.verdict(inspect(OfficePackageFixtures.zip(parts))) == verdict

        where:
        xml                                                                                   || verdict
        '<document xmlns="http://schemas.openxmlformats.org/wordprocessingml/2006/main"/>'    || 'CHECKED'
        '<document xmlns="http://purl.oclc.org/ooxml/wordprocessingml/main"/>'                || 'CHECKED'
        '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"/>'|| 'CHECKED'
        '<other xmlns="http://schemas.openxmlformats.org/wordprocessingml/2006/main"/>'       || 'FORMAT'
        '<document xmlns="urn:other"/>'                                                       || 'FORMAT'
        '<document/>'                                                                         || 'FORMAT'
    }

    def "only the main document's root element is held to the kind"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        OfficePackageFixtures.withMainBody(parts, '<document xmlns="urn:nested"/>')

        expect:
        inspect(OfficePackageFixtures.zip(parts)) instanceof OfficePackageInspection.Checked
    }

    def "a member limit bounds the entries by their actual count"() {
        expect:
        OfficePackageRequestBuilder.verdict(inspect(CHECKED, [members: limit])) == verdict

        where:
        limit           || verdict
        LIMIT_AT_COUNT  || 'CHECKED'
        LIMIT_ONE_SHORT || 'MEMBERS'
        1               || 'MEMBERS'
    }

    def "stops with the cancelled result when the cancel signal arrives at any poll before the minimum poll count"() {
        given:
        def polls = new AtomicInteger()

        when:
        def result = inspect(CHECKED, [cancelled: { polls.getAndIncrement() >= point }])

        then:
        result == new OfficePackageInspection.Cancelled()

        where:
        point << (0..<MINIMUM_POLLS).toList()
    }

    def "a cancel signal that only arrives beyond any poll the inspection makes leaves the package checked"() {
        given:
        def polls = new AtomicInteger()

        when:
        def result = inspect(CHECKED, [cancelled: { polls.getAndIncrement() >= POLL_BOUND }])

        then:
        verifyAll {
            OfficePackageRequestBuilder.verdict(result) == 'CHECKED'
            polls.get() >= MINIMUM_POLLS
            polls.get() < POLL_BOUND
        }
    }

    def "an encrypted compound file is cancelled before any work and after its inspection and is otherwise classified"() {
        given:
        def polls = new AtomicInteger()
        byte[] encrypted = OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD)

        expect:
        inspect(encrypted, [cancelled: { polls.getAndIncrement() >= point }]) == outcome

        where:
        point                           || outcome
        POLL_BEFORE_ANY_WORK            || new OfficePackageInspection.Cancelled()
        POLL_AFTER_COMPOUND_INSPECTION  || new OfficePackageInspection.Cancelled()
        POLL_BOUND                      || rejected(OfficePackageRefusal.ENCRYPTED)
    }

    def "the main document may not carry a document type declaration"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        parts[OfficePackageFixtures.MAIN_PART] = OfficePackageFixtures.utf8(
                "<!DOCTYPE document [<!ENTITY owner \"x\">]><document xmlns=\"${OfficePackageFixtures.WORD_NAMESPACE}\">&owner;</document>")

        expect:
        inspect(OfficePackageFixtures.zip(parts)) == rejected(OfficePackageRefusal.XML_DTD_FORBIDDEN)
    }

    def "a part without a relationships part of its own contributes no relationship while its neighbours still do"() {
        given:
        def parts = CheckedPackage.parts()
        parts['letters/extra.xml'] = OfficePackageFixtures.utf8('<x/>')
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(new String(parts['[Content_Types].xml'], StandardCharsets.UTF_8)
                .replace('</Types>', '<Default Extension="xml" ContentType="application/xml"/></Types>'))

        when:
        def result = inspect(OfficePackageFixtures.zip(parts))

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Checked
            result.relationships() == CheckedPackage.rootRelationships() + CheckedPackage.mainRelationships()
        }
    }

    def "a relationships part whose source part is missing is unreadable"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        parts['letters/_rels/ghost.xml.rels'] = OfficePackageFixtures.relationshipsXml([
            ['a', OfficePackageFixtures.HYPERLINK_TYPE, 'https://example.org', 'External']])

        expect:
        inspect(OfficePackageFixtures.zip(parts)) == rejected(OfficePackageRefusal.RELATIONSHIPS_UNREADABLE)
    }

    def "a four byte input that starts like a ZIP is inspected as one and found inconsistent, not mistaken for a short file"() {
        expect:
        inspect([0x50, 0x4b, 0x03, 0x04] as byte[]) == rejected(OfficePackageRefusal.INCONSISTENT_ENTRY)
    }

    def "a member that is not parsed as XML is still read through, so corrupt stored data is found"() {
        given:
        def parts = withContentTypes(OfficePackageFixtures.wordParts(), '</Types>', '<Default Extension="bin" ContentType="application/octet-stream"/></Types>')
        parts['letters/blob.bin'] = ('0123456789' * 10).getBytes('US-ASCII')
        def built = ZipImages.build(ZipImages.packageEntries(parts, [method: ZipImages.STORED]))
        byte[] corrupt = built.bytes.clone()
        corrupt[(int) built.entries[BLOB_ENTRY_INDEX].dataOffset + CORRUPTED_OFFSET_IN_DATA] = CORRUPT_BYTE

        expect:
        inspect(built.bytes) instanceof OfficePackageInspection.Checked
        inspect(corrupt) == rejected(OfficePackageRefusal.INCONSISTENT_ENTRY)
    }

    def "a genuine read failure during the inspection is rethrown instead of being reported as an inconsistent entry"() {
        given:
        def built = ZipImages.build(ZipImages.packageEntries(OfficePackageFixtures.wordParts()))
        Path file = OfficePackageFixtures.write(directory, 'failing.docx', built.bytes)
        def failing = OfficeCandidateFixtures.failAt(file, built.entries[MAIN_PART_ENTRY_INDEX].dataOffset, new IOException('disk'))

        when:
        FileContentInspection.inspectOfficePackage(new OfficePackageRequestBuilder()
                .input(failing.path).build())

        then:
        IOException failure = thrown()
        failure.message == 'disk'
    }
}
