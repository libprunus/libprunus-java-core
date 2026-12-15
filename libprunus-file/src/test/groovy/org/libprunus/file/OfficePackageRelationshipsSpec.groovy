package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionLimitsBuilder
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.RefusalLog
import org.libprunus.file.fixture.RelationshipLoads
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageRelationshipsSpec extends Specification {
    private static final String TRANSITIONAL = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
    private static final String STRICT = 'http://purl.oclc.org/ooxml/officeDocument/relationships'
    private static final String PACKAGE_NAMESPACE = 'http://schemas.openxmlformats.org/package/2006/relationships'
    private static final OfficePackageInspection.Rejected UNREADABLE = OfficePackageRequestBuilder.rejected(OfficePackageRefusal.RELATIONSHIPS_UNREADABLE)
    private static final String MAIN = "<Relationship Id=\"opening\" Type=\"${TRANSITIONAL}/officeDocument\" Target=\"letters/main.xml\"/>"
    private static final String PRIVATE_MARKER = 'private-relationship-sample'

    @TempDir Path directory

    private static byte[] relationships(String body, String namespace = PACKAGE_NAMESPACE, String root = 'Relationships') {
        OfficePackageFixtures.utf8("<${root} xmlns=\"${namespace}\">${body}</${root}>")
    }

    private Map<String, byte[]> parts(String rootBody = MAIN) {
        def parts = OfficePackageFixtures.wordParts()
        parts['_rels/.rels'] = relationships(rootBody)
        parts
    }

    private OfficePackageInspection inspect(Map<String, byte[]> parts) {
        OfficePackageRequestBuilder.inspect(directory, OfficePackageFixtures.zip(parts))
    }

    def "lists root relationships in document order with their resolved internal and verbatim external targets"() {
        given:
        def parts = parts(MAIN + "<Relationship Id=\"site\" Type=\"${TRANSITIONAL}/hyperlink\" Target=\"https://example.org/a b\" TargetMode=\"External\"/>"
                .replace('a b', 'a%20b'))

        when:
        def result = inspect(parts)

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Checked
            result.relationships()*.target() == [
                new OfficePackageInspection.RelationshipTarget.Internal(new URI('/letters/main.xml')),
                new OfficePackageInspection.RelationshipTarget.External(new URI('https://example.org/a%20b'))
            ]
            result.relationships()*.origin().every { it instanceof OfficePackageInspection.RelationshipOrigin.Root }
            result.relationships()*.type() == [new URI(TRANSITIONAL + '/officeDocument'), new URI(TRANSITIONAL + '/hyperlink')]
        }
    }

    def "an internal target is reported with the spelling of the relationship, not the stored member name"() {
        given:
        def parts = parts()
        parts['_rels/.rels'] = relationships(MAIN.replace('letters/main.xml', 'Letters/MAIN.xml'))

        expect:
        inspect(parts).relationships()[0].target() == new OfficePackageInspection.RelationshipTarget.Internal(new URI('/Letters/MAIN.xml'))
    }

    def "accepts the strict relationship vocabulary for the main document"() {
        given:
        def parts = parts("<Relationship Id=\"opening\" Type=\"${STRICT}/officeDocument\" Target=\"letters/main.xml\"/>")

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == 'CHECKED'
    }

    def "reports the relationships of a part against the base of that part"() {
        given:
        def parts = parts()
        parts['letters/styles.xml'] = OfficePackageFixtures.utf8('<styles/>')
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(new String(parts['[Content_Types].xml'], 'UTF-8').replace('</Types>',
                '<Override PartName="/letters/styles.xml" ContentType="application/vnd.example+xml"/></Types>'))
        parts['letters/_rels/main.xml.rels'] = relationships(
                "<Relationship Id=\"s\" Type=\"${TRANSITIONAL}/styles\" Target=\"styles.xml\"/>" +
                "<Relationship Id=\"up\" Type=\"${TRANSITIONAL}/styles\" Target=\"../letters/styles.xml\"/>")

        when:
        def result = inspect(parts)

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Checked
            result.relationships().drop(1)*.origin() == [new OfficePackageInspection.RelationshipOrigin.Part(new URI('/letters/main.xml'))] * 2
            result.relationships().drop(1)*.target() ==
                    [new OfficePackageInspection.RelationshipTarget.Internal(new URI('/letters/styles.xml'))] * 2
        }
    }

    def "the package count includes the root and refuses before inspecting a later XML part"() {
        given:
        def parts = RelationshipLoads.withMainRelationships(parts(), 2)
        OfficePackageFixtures.withCoreProperties(parts, '<!DOCTYPE properties><properties/>')
        def limits = new FileInspectionLimitsBuilder().maximumOfficeRelationshipsPerPackage(3).build()

        when:
        def result = OfficePackageRequestBuilder.inspect(directory, OfficePackageFixtures.zip(parts), [limits: limits])

        then:
        result == UNREADABLE
    }

    def "an invalid relationship ID logs one rule and stage without the ID or target"() {
        given:
        def parts = parts(MAIN + "<Relationship Id=\"1${PRIVATE_MARKER}\" Type=\"${TRANSITIONAL}/hyperlink\" " +
                "Target=\"https://example.org/${PRIVATE_MARKER}\" TargetMode=\"External\"/>")
        def logs = RefusalLog.capture()

        when:
        def result = inspect(parts)

        then:
        verifyAll {
            result == UNREADABLE
            logs.refusals() == ['FINE Office inspection refused: rule=malformed-xml stage=relationships']
            logs.omits(PRIVATE_MARKER)
        }

        cleanup:
        logs?.close()
    }

    private static String text(int codePoint) {
        new String(Character.toChars(codePoint))
    }

    private String verdictOfId(String id) {
        OfficePackageRequestBuilder.verdict(inspect(parts(MAIN +
                "<Relationship Id=\"${id}\" Type=\"${TRANSITIONAL}/hyperlink\" Target=\"https://example.org\" TargetMode=\"External\"/>")))
    }

    def "an identifier may start with every code point at the edges of the XML name start ranges"() {
        expect:
        verdictOfId(text(codePoint)) == 'CHECKED'

        where:
        codePoint << [0x41, 0x5a, 0x61, 0x7a, 0x5f, 0xc0, 0xd6, 0xd8, 0xf6, 0xf8, 0x2ff, 0x370, 0x37d, 0x37f, 0x1fff,
                0x200c, 0x200d, 0x2070, 0x218f, 0x2c00, 0x2fef, 0x3001, 0xd7ff, 0xf900, 0xfdcf, 0xfdf0, 0xfffd, 0x10000, 0xeffff]
    }

    def "an identifier may not start with a code point just outside a name start range or with a name only character"() {
        expect:
        verdictOfId(text(codePoint)) == 'RELATIONSHIPS_UNREADABLE'

        where:
        codePoint << [0x30, 0x39, 0x2d, 0x2e, 0x40, 0x5b, 0x60, 0x7b, 0x20, 0xb7, 0xbf, 0xd7, 0xf7, 0x300, 0x36f, 0x37e,
                0x2000, 0x200b, 0x200e, 0x203f, 0x2040, 0x206f, 0x2190, 0x2bff, 0x2ff0, 0x3000, 0xe000, 0xf8ff, 0xfdd0,
                0xfdef, 0xf0000]
    }

    def "after the first character an identifier may also hold digits, hyphen, dot, the middle dot and the combining ranges"() {
        expect:
        verdictOfId('a' + text(codePoint) + 'b') == 'CHECKED'

        where:
        codePoint << [0x30, 0x39, 0x2d, 0x2e, 0xb7, 0x300, 0x36f, 0x203f, 0x2040, 0x41, 0x5f, 0x10000]
    }

    def "after the first character an identifier may not hold code points just outside the name character ranges"() {
        expect:
        verdictOfId('a' + text(codePoint) + 'b') == 'RELATIONSHIPS_UNREADABLE'

        where:
        codePoint << [0x2f, 0x3a, 0x20, 0x2c, 0xb6, 0xb8, 0xbf, 0xd7, 0xf7, 0x37e, 0x2000, 0x203e, 0x2041, 0x206f, 0xf0000]
    }

    def "refuses a relationships document that is misshapen"() {
        expect:
        inspect(parts() + [('_rels/.rels'): bytes]) == UNREADABLE

        where:
        bytes << [
            relationships(MAIN, 'urn:other'),
            relationships(MAIN, PACKAGE_NAMESPACE, 'Other'),
            relationships(MAIN + '<Other Id="x" Type="a:b" Target="y"/>'),
            relationships(MAIN + "<Relationship xmlns=\"urn:other\" Id=\"x\" Type=\"a:b\" Target=\"y\"/>"),
            relationships(MAIN + '<Relationship Id="x" Type="a:b" Target="y"><Relationship Id="z" Type="a:b" Target="y"/></Relationship>'),
            OfficePackageFixtures.utf8('<Relationships xmlns="' + PACKAGE_NAMESPACE + '"><Relationship'),
            OfficePackageFixtures.utf8('<Relationships xmlns="' + PACKAGE_NAMESPACE + '">text' + MAIN + '</Relationships>')
        ]
    }

    def "refuses a relationship with a missing, empty or invalid attribute"() {
        given:
        def broken = parts(MAIN + "<Relationship ${attributes}/>")

        expect:
        inspect(broken) == UNREADABLE

        where:
        attributes << [
            'Type="a:b" Target="https://example.org"',
            'Id="x" Target="https://example.org"',
            'Id="x" Type="a:b"',
            'Id="" Type="a:b" Target="https://example.org"',
            'Id="x" Type="" Target="https://example.org"',
            'Id="x" Type="a:b" Target=""',
            'Id="opening" Type="a:b" Target="https://example.org"',
            'Id="x" Type="relative" Target="https://example.org"',
            'Id="x" Type="a b" Target="https://example.org"',
            'Id="x" Type="a:b" Target="https://example.org" TargetMode="external"',
            'Id="x" Type="a:b" Target="https://example.org" TargetMode=""',
            'Id="x" Type="a:b" Target="a b" TargetMode="External"',
            'Id="x" Type="a:b" Target="nowhere.xml"',
            'Id="x" Type="a:b" Target="[Content_Types].xml"',
            'Id="x" Type="a:b" Target="_rels/.rels"',
            'Id="x" Type="a:b" Target="https://example.org" TargetMode="Internal"'
        ]
    }

    def "accepts an explicit internal mode and a case difference in neither the id nor the type"() {
        given:
        def parts = parts(MAIN.replace('Target=', 'TargetMode="Internal" Target=') +
                '<Relationship Id="Opening" Type="a:b" Target="letters/main.xml"/>')

        expect:
        inspect(parts).relationships().size() == 2
    }

    def "the main document must be internal and named by exactly one office document relationship"() {
        expect:
        inspect(parts(body)) == UNREADABLE

        where:
        body << [
            '',
            "<Relationship Id=\"o\" Type=\"${TRANSITIONAL}/officeDocument\" Target=\"https://example.org/m\" TargetMode=\"External\"/>",
            "<Relationship Id=\"o\" Type=\"${STRICT}/officeDocument\" Target=\"https://example.org/m\" TargetMode=\"External\"/>",
            MAIN + MAIN.replace('opening', 'again'),
            MAIN + "<Relationship Id=\"again\" Type=\"${STRICT}/officeDocument\" Target=\"letters/main.xml\"/>"
        ]
    }

    def "an office document relationship that is not from the root does not name the main document"() {
        given:
        def parts = parts()
        parts['letters/_rels/main.xml.rels'] = relationships(
                "<Relationship Id=\"o\" Type=\"${TRANSITIONAL}/officeDocument\" Target=\"main.xml\"/>")

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == 'CHECKED'
    }

    def "whether a target is parsed as XML depends on its content type and on the role of the relationship that reaches it"() {
        given:
        def parts = parts(MAIN + "<Relationship Id=\"b\" Type=\"${type}\" Target=\"blob.bin\"/>")
        parts['blob.bin'] = new byte[]{0x01, 0x02, 0x03}
        def types = parts['[Content_Types].xml']
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(new String(types, 'UTF-8').replace('</Types>',
                "<Default Extension=\"bin\" ContentType=\"${contentType}\"/></Types>"))

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == verdict

        where:
        type                                                                  | contentType                || verdict
        TRANSITIONAL + '/image'                                               | 'application/octet-stream' || 'CHECKED'
        STRICT + '/image'                                                     | 'image/png'                || 'CHECKED'
        TRANSITIONAL + '/hyperlink'                                           | 'image/jpeg'               || 'CHECKED'
        'urn:other/image'                                                     | 'application/octet-stream' || 'CHECKED'
        'http://schemas.microsoft.com/office/2006/relationships/vbaProject'   | 'application/vnd.ms-office.vbaProject' || 'CHECKED'
        TRANSITIONAL + '/styles'                                              | 'application/octet-stream' || 'XML_UNREADABLE'
        TRANSITIONAL + '/image'                                               | 'application/xml'          || 'XML_UNREADABLE'
        TRANSITIONAL + '/styles'                                              | 'text/xml'                 || 'XML_UNREADABLE'
        'urn:other/image'                                                     | 'application/vnd.x+xml'    || 'XML_UNREADABLE'
    }

    def "a relationships part must belong to a part that exists and is not itself a relationships or content types part"() {
        given:
        def parts = parts()
        parts[name] = relationships('')

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == verdict

        where:
        name                                  || verdict
        'letters/_rels/main.xml.rels'         || 'CHECKED'
        'letters/_rels/ghost.xml.rels'        || 'RELATIONSHIPS_UNREADABLE'
        '_rels/x.rels.rels'                   || 'RELATIONSHIPS_UNREADABLE'
        'letters/main.xml.rels'               || 'XML_UNREADABLE'
        'x_rels/main.xml.rels'                || 'XML_UNREADABLE'
    }

    def "a relationships part named after the content types part is refused as an invalid member name"() {
        given:
        def parts = parts()
        parts['_rels/[Content_Types].xml.rels'] = relationships('')

        expect:
        inspect(parts) == OfficePackageRequestBuilder.rejected(OfficePackageRefusal.AMBIGUOUS_MEMBER)
    }

    def "a relationship reference in a part must match a relationship of that same part"() {
        given:
        def parts = parts()
        OfficePackageFixtures.withMainBody(parts, "<body><hyperlink ${attribute}=\"${id}\"/></body>")
        parts['letters/_rels/main.xml.rels'] = relationships(
                "<Relationship Id=\"known\" Type=\"${TRANSITIONAL}/hyperlink\" Target=\"https://example.org\" TargetMode=\"External\"/>")

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == verdict

        where:
        attribute                                   | id        || verdict
        'r:id'                                      | 'known'   || 'CHECKED'
        'r:id'                                      | 'other'   || 'RELATIONSHIPS_UNREADABLE'
        'r:id'                                      | 'opening' || 'RELATIONSHIPS_UNREADABLE'
        'r:id'                                      | 'KNOWN'   || 'RELATIONSHIPS_UNREADABLE'
        'x'                                         | 'other'   || 'CHECKED'
    }

    def "references in the strict namespace and the office VML relid attribute are checked like the transitional ones"() {
        given:
        def parts = parts()
        parts['letters/main.xml'] = OfficePackageFixtures.utf8(
                "<document xmlns=\"${OfficePackageFixtures.WORD_NAMESPACE}\" xmlns:s=\"${STRICT}\" " +
                'xmlns:o="urn:schemas-microsoft-com:office:office" xmlns:r="' + TRANSITIONAL + '">' +
                "<body><x ${attribute}=\"${id}\"/></body></document>")
        parts['letters/_rels/main.xml.rels'] = relationships(
                "<Relationship Id=\"known\" Type=\"${TRANSITIONAL}/hyperlink\" Target=\"https://example.org\" TargetMode=\"External\"/>")

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == verdict

        where:
        attribute   | id       || verdict
        's:id'      | 'known'  || 'CHECKED'
        's:id'      | 'other'  || 'RELATIONSHIPS_UNREADABLE'
        'o:relid'   | 'known'  || 'CHECKED'
        'o:relid'   | 'other'  || 'RELATIONSHIPS_UNREADABLE'
        'o:title'   | 'other'  || 'CHECKED'
    }

    def "a reference in a part without any relationships is dangling, even when the root holds the id"() {
        given:
        def parts = parts()
        OfficePackageFixtures.withMainBody(parts, '<body><hyperlink r:id="opening"/></body>')

        expect:
        inspect(parts) == UNREADABLE
    }

    def "a part whose relationships part is empty holds no identifiers to reference"() {
        given:
        def parts = parts()
        OfficePackageFixtures.withMainBody(parts, '<body><hyperlink r:id="x"/></body>')
        parts['letters/_rels/main.xml.rels'] = relationships('')

        expect:
        inspect(parts) == UNREADABLE
    }

    def "the same identifier may be used in different relationships parts"() {
        given:
        def parts = parts()
        parts['letters/_rels/main.xml.rels'] = relationships(
                "<Relationship Id=\"opening\" Type=\"${TRANSITIONAL}/hyperlink\" Target=\"https://example.org\" TargetMode=\"External\"/>")

        expect:
        OfficePackageRequestBuilder.verdict(inspect(parts)) == 'CHECKED'
    }
}
