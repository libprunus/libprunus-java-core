package org.libprunus.file

import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.zip.CRC32
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.FileInspectionLimitsBuilder
import org.libprunus.file.fixture.OfficeCandidateFixtures
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OfficeInspectionEntryPoint
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.RefusalLog
import org.libprunus.file.fixture.ZipImages
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageContentTypeAndRelationshipRulesIntegrationSpec extends Specification {
    private static final String PACKAGE_RELATIONSHIPS = 'http://schemas.openxmlformats.org/package/2006/relationships'
    private static final String TRANSITIONAL = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
    private static final String THUMBNAIL = PACKAGE_RELATIONSHIPS + '/metadata/thumbnail'
    private static final byte[] NOT_XML = [(byte) 0xff, (byte) 0xd8, 0x00, 0x3c, 0x26] as byte[]
    private static final int FILLER_BYTES = 2000
    private static final int MANY_NODES = 120_000
    private static final long FEW_NODES = 100
    private static final long SIGNATURE_LOOKALIKE_CRC = 0x08074b50L
    private static final byte[] SIGNATURE_LOOKALIKE_CONTENT = [(byte) 172, 10, 122, (byte) 213] as byte[]
    private static final String THUMBNAIL_EXTENSION = 'dat'
    private static final String THUMBNAIL_PART = 'docProps/thumbnail.' + THUMBNAIL_EXTENSION

    private enum ContentTypeDeclaration {
        DEFAULT('<Default Extension="' + THUMBNAIL_EXTENSION + '"'), OVERRIDE('<Override PartName="/' + THUMBNAIL_PART + '"')

        private final String opening

        ContentTypeDeclaration(String opening) {
            this.opening = opening
        }

        String withType(String type) {
            "${opening} ContentType=\"${type}\"/>"
        }
    }

    @TempDir Path directory

    private static Map<String, byte[]> withTypes(Map<String, byte[]> parts, String additions) {
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(new String(parts['[Content_Types].xml'], StandardCharsets.UTF_8)
                .replace('</Types>', additions + '</Types>'))
        parts
    }

    private OfficePackageInspection inspect(Map<String, byte[]> parts) {
        OfficePackageRequestBuilder.inspect(directory, OfficePackageFixtures.zip(parts))
    }

    private Path packageWithThumbnailType(ContentTypeDeclaration declaration, String type) {
        def parts = withTypes(OfficePackageFixtures.wordParts(), declaration.withType(type))
        OfficePackageFixtures.withRootRelationship(parts, 'thumb', THUMBNAIL, THUMBNAIL_PART)
        parts[THUMBNAIL_PART] = NOT_XML
        OfficePackageFixtures.write(directory, 'typed.docx', OfficePackageFixtures.zip(parts))
    }

    def "the #entryPoint accepts token punctuation in both halves of a #declaration content type"() {
        given:
        Path file = packageWithThumbnailType(declaration, 'image+sample/vnd.example+data')
        def limits = new FileInspectionLimitsBuilder().build()
        def logs = RefusalLog.capture()

        when:
        String verdict = entryPoint.inspect(file, limits)

        then:
        verifyAll {
            verdict == expected
            logs.refusals().isEmpty()
        }

        cleanup:
        logs?.close()

        where:
        [entryPoint, declaration] << [OfficeInspectionEntryPoint.values().toList(), ContentTypeDeclaration.values().toList()].combinations()
        expected = switch (entryPoint) {
            case OfficeInspectionEntryPoint.DETECTOR -> FileInspectionResult.MATCH.name()
            case OfficeInspectionEntryPoint.PACKAGE_REQUEST -> 'CHECKED'
        }
    }

    def "the #entryPoint refuses a #declaration with #fault.tag, returns no inventory and logs the manifest rule"() {
        given:
        Path file = packageWithThumbnailType(declaration, fault.type)
        def limits = new FileInspectionLimitsBuilder().build()
        def logs = RefusalLog.capture()

        when:
        def result = switch (entryPoint) {
            case OfficeInspectionEntryPoint.DETECTOR -> OfficeInspectionEntryPoint.detect(file, limits)
            case OfficeInspectionEntryPoint.PACKAGE_REQUEST -> OfficeInspectionEntryPoint.request(file, limits)
        }

        then:
        List<String> actualRefusals = logs.refusals()
        List<String> expectedRefusals = ['FINE Office inspection refused: rule=malformed-xml stage=content-types']
        !actualRefusals.isEmpty()
        !expectedRefusals.isEmpty()
        actualRefusals.size() == expectedRefusals.size()
        verifyAll {
            result == expected
            actualRefusals == expectedRefusals
            logs.omits(fault.type)
        }

        cleanup:
        logs?.close()

        where:
        [entryPoint, declaration, fault] << [OfficeInspectionEntryPoint.values().toList(), ContentTypeDeclaration.values().toList(), TokenFault.values().toList()].combinations()
        expected = switch (entryPoint) {
            case OfficeInspectionEntryPoint.DETECTOR -> FileInspectionResult.MISMATCH
            case OfficeInspectionEntryPoint.PACKAGE_REQUEST -> new OfficePackageInspection.Rejected(OfficePackageRefusal.XML_UNREADABLE)
        }
    }

    private enum TokenFault {
        NON_ASCII_TYPE('a non-ASCII letter before the slash', 'imagé+sample/vnd.example+data'),
        NON_ASCII_SUBTYPE('a non-ASCII letter after the slash', 'image+sample/vnd.examplé+data'),
        EMPTY_TYPE('an empty type', '/vnd.example+data'),
        EMPTY_SUBTYPE('an empty subtype', 'image+sample/'),
        EXTRA_SLASH('an extra slash', 'image+sample/vnd.example/data')

        final String tag
        final String type

        TokenFault(String tag, String type) {
            this.tag = tag
            this.type = type
        }
    }

    def "a thumbnail image behind a thumbnail relationship is listed and never parsed"() {
        given:
        def parts = withTypes(OfficePackageFixtures.wordParts(), '<Default Extension="jpeg" ContentType="image/jpeg"/>')
        OfficePackageFixtures.withRootRelationship(parts, 'thumb', THUMBNAIL, 'docProps/thumbnail.jpeg')
        parts['docProps/thumbnail.jpeg'] = NOT_XML

        when:
        def result = inspect(parts)

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Checked
            result.relationships()*.type().contains(new URI(THUMBNAIL))
            result.relationships()*.target().contains(new OfficePackageInspection.RelationshipTarget.Internal(new URI('/docProps/thumbnail.jpeg')))
        }
    }

    def "a part is parsed as XML exactly when its content type is application xml, text xml or a plus xml type"() {
        given:
        def parts = withTypes(OfficePackageFixtures.wordParts(),
                "<Override PartName=\"/letters/odd.${extension}\" ContentType=\"${type}\"/>")
        parts["letters/odd.${extension}".toString()] = NOT_XML

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == verdict

        where:
        extension | type                              || verdict
        'dat'     | 'application/xml'                 || 'XML_UNREADABLE'
        'dat'     | 'text/xml'                        || 'XML_UNREADABLE'
        'dat'     | 'application/vnd.example+xml'     || 'XML_UNREADABLE'
        'dat'     | 'image/jpeg'                      || 'CHECKED'
        'dat'     | 'application/octet-stream'        || 'CHECKED'
        'dat'     | 'application/xmlx'                || 'CHECKED'
        'dat'     | 'text/xmlish'                     || 'CHECKED'
        'xml'     | 'application/octet-stream'        || 'CHECKED'
        'vml'     | 'image/png'                       || 'CHECKED'
    }

    def "a part missing from the content type table is unreadable"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        OfficePackageFixtures.withRootRelationship(parts, 'extra', "${TRANSITIONAL}/hyperlink", 'letters/untyped')
        parts['letters/untyped'] = NOT_XML

        expect:
        inspect(parts) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.XML_UNREADABLE)
    }

    def "a part declared twice with conflicting types is unreadable"() {
        given:
        def parts = withTypes(OfficePackageFixtures.wordParts(), additions)

        expect:
        inspect(parts) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.XML_UNREADABLE)

        where:
        additions << [
            '<Override PartName="/letters/a.dat" ContentType="image/png"/><Override PartName="/letters/a.dat" ContentType="image/jpeg"/>',
            '<Default Extension="dat" ContentType="image/png"/><Default Extension="DAT" ContentType="image/jpeg"/>'
        ]
    }

    def "a target that differs from the stored member name only by case is listed with its own spelling"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        parts['_rels/.rels'] = OfficePackageFixtures.utf8("<Relationships xmlns=\"${PACKAGE_RELATIONSHIPS}\">" +
                "<Relationship Id=\"opening\" Type=\"${TRANSITIONAL}/officeDocument\" Target=\"Letters/MAIN.xml\"/></Relationships>")

        when:
        def result = inspect(parts)

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Checked
            result.relationships()[0].target() == new OfficePackageInspection.RelationshipTarget.Internal(new URI('/Letters/MAIN.xml'))
        }
    }

    def "an absent XML node bound leaves only the expanded byte bound, so a package of many nodes at exactly that bound is checked"() {
        given:
        def body = '<body>' + ('<p/>' * MANY_NODES) + '</body>'
        byte[] bytes = OfficePackageFixtures.zip(OfficePackageFixtures.withMainBody(OfficePackageFixtures.wordParts(), body))
        long exact = OfficePackageFixtures.memberBytes(bytes)

        expect:
        OfficePackageRequestBuilder.verdict(OfficePackageRequestBuilder.inspect(directory, bytes,
                [expanded: exact])) == 'CHECKED'
        OfficePackageRequestBuilder.verdict(OfficePackageRequestBuilder.inspect(directory, bytes,
                [expanded: exact, nodes: FEW_NODES])) == 'XML_STRUCTURE'
    }

    def "a part with neither its own relationships nor any reference is accepted"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        OfficePackageFixtures.withMainBody(parts, '<body><p unrelated="r:id"/></body>')

        expect:
        !parts.containsKey(OfficePackageFixtures.MAIN_RELATIONSHIPS_PART)
        OfficePackageRequestBuilder.verdict(inspect(parts)) == 'CHECKED'
    }

    def "an unsigned twelve byte data descriptor whose checksum equals the descriptor signature is refused as inconsistent, because the sequential reader would take it as a signed one"() {
        given:
        def crc = new CRC32()
        crc.update(SIGNATURE_LOOKALIKE_CONTENT)
        def parts = withTypes(OfficePackageFixtures.wordParts(), '<Default Extension="bin" ContentType="application/octet-stream"/>')
        parts['letters/blob.bin'] = SIGNATURE_LOOKALIKE_CONTENT
        def entries = ZipImages.packageEntries(parts, [descriptor: ZipImages.Descriptor.NARROW])

        expect:
        crc.value == SIGNATURE_LOOKALIKE_CRC
        OfficePackageRequestBuilder.inspect(directory, ZipImages.build(entries).bytes) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.INCONSISTENT_ENTRY)
    }

    def "an archive comment holding an end record signature leaves a valid package matched by the format detector and checked by the package inspection"() {
        given:
        def image = ZipImages.build(ZipImages.packageEntries(OfficePackageFixtures.wordParts()), false, comment)
        Path file = OfficePackageFixtures.write(directory, 'commented.docx', image.bytes)

        when:
        def format = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file,
                new FileInspectionBudgetBuilder().build())
        def checked = OfficePackageRequestBuilder.inspect(directory, image.bytes)

        then:
        verifyAll {
            format == FileInspectionResult.MATCH
            OfficePackageRequestBuilder.verdict(checked) == 'CHECKED'
        }

        where:
        comment << ['plain', 'PK\u0005\u0006', 'PK\u0005\u0006' + ('y' * 100), ('x' * 30) + 'PK\u0005\u0006' + ('\u0000' * 18)]
    }

    def "a very large number of plausible end record candidates in the comment exhaust the physical read bound and give no relationships"() {
        given:
        byte[] bytes = OfficeCandidateFixtures.comments(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD), 512)
        Path file = OfficePackageFixtures.write(directory, 'private-commented-package.docx', bytes)
        def request = new OfficePackageRequestBuilder().input(file).build()
        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspectOfficePackage(request)

        then:
        verifyAll {
            result == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.TOO_COMPLEX)
            logs.refusals() == ['FINE Office inspection refused: rule=complexity stage=package']
            logs.omits('private-commented-package.docx')
        }

        cleanup:
        logs?.close()
    }

    def "a part beyond the expanded bound is refused when it is read, ahead of a later invalid part"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        parts['letters/filler.bin'] = new byte[FILLER_BYTES]
        withTypes(parts, '<Default Extension="bin" ContentType="application/octet-stream"/>')
        parts['docProps/core.xml'] = OfficePackageFixtures.utf8('<!DOCTYPE a [<!ENTITY b "c">]><a/>')
        OfficePackageFixtures.withRootRelationship(parts, 'meta', PACKAGE_RELATIONSHIPS + '/metadata/core-properties', 'docProps/core.xml')
        withTypes(parts, '<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>')
        byte[] bytes = OfficePackageFixtures.zip(parts)
        long total = OfficePackageFixtures.memberBytes(bytes)
        long beforeInvalidPart = total - parts['docProps/core.xml'].length

        expect:
        OfficePackageRequestBuilder.inspect(directory, bytes, [expanded: beforeInvalidPart - 1]) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.EXPANDED_BYTES)
        OfficePackageRequestBuilder.inspect(directory, bytes, [expanded: total]) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.XML_DTD_FORBIDDEN)
    }

    def "a part reached through a relationship the downstream reader parses as XML is parsed whatever content type it declares"() {
        given:
        def parts = withTypes(OfficePackageFixtures.wordParts(),
                "<Override PartName=\"/letters/linked.dat\" ContentType=\"${declared}\"/>")
        OfficePackageFixtures.withMainRelationships(parts, [['linked', "${TRANSITIONAL}/${relationship}".toString(), 'linked.dat', null]])
        parts['letters/linked.dat'] = NOT_XML

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == verdict

        where:
        relationship | declared                       || verdict
        'styles'     | 'application/octet-stream'     || 'XML_UNREADABLE'
        'numbering'  | 'application/octet-stream'     || 'XML_UNREADABLE'
        'settings'   | 'application/octet-stream'     || 'XML_UNREADABLE'
        'footnotes'  | 'application/octet-stream'     || 'XML_UNREADABLE'
        'header'     | 'application/octet-stream'     || 'XML_UNREADABLE'
        'footer'     | 'application/octet-stream'     || 'XML_UNREADABLE'
        'image'      | 'application/octet-stream'     || 'CHECKED'
        'hyperlink'  | 'application/octet-stream'     || 'CHECKED'
    }

    def "a styles part that declares an XML content type and holds well formed XML is checked"() {
        given:
        def parts = withTypes(OfficePackageFixtures.wordParts(),
                '<Override PartName="/letters/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>')
        OfficePackageFixtures.withMainRelationships(parts, [['styles', "${TRANSITIONAL}/styles".toString(), 'styles.xml', null]])
        parts['letters/styles.xml'] = OfficePackageFixtures.utf8('<styles/>')

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == 'CHECKED'
    }
}
