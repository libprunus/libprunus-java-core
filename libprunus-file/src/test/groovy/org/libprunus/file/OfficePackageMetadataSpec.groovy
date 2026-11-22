package org.libprunus.file

import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OfficeFileFixtures
import spock.lang.Specification

class OfficePackageMetadataSpec extends Specification {
    private final FileInspectionBudget budget = new FileInspectionBudgetBuilder().build()

    def "content types with an invalid structure are refused as malformed metadata"() {
        given:
        def metadata = new OfficePackageMetadata()

        when:
        metadata.contentTypes(xml(content), budget)

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid Office package metadata'

        where:
        content << [
            '<Types xmlns="urn:other"/>',
            '<Other xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="/a.xml" ContentType="x"><Nested/></Override></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Unknown/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="/a.xml" ContentType="x"/><Override PartName="/A.xml" ContentType="y"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Default Extension="xml" ContentType="x"/><Default Extension="XML" ContentType="y"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override ContentType="x"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="/a.xml"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Default Extension="" ContentType="x"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="" ContentType="x"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="/a/" ContentType="x"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="/" ContentType="x"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="../a.xml" ContentType="x"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="/a\\\\b.xml" ContentType="x"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="urn:a" ContentType="x"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="http://example.invalid/a.xml" ContentType="x"/></Types>',
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '<Override PartName="/a.xml#f" ContentType="x"/></Types>'
        ]
    }

    def "relationships with an invalid structure are refused as malformed metadata"() {
        given:
        def metadata = new OfficePackageMetadata()

        when:
        metadata.relationships(xml(content), budget)

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid Office package metadata'

        where:
        content << [
            '<Relationships xmlns="urn:other"/>',
            '<Other xmlns="http://schemas.openxmlformats.org/package/2006/relationships"/>',
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Id="a" Type="t"><Nested/></Relationship></Relationships>',
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Other Id="a" Type="t"/></Relationships>',
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Id="a" Type="t"/><Relationship Id="a" Type="t"/></Relationships>',
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Type="t"/></Relationships>',
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Id="a"/></Relationships>',
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Id="a" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="a.xml"/><Relationship Id="b" Type="http://purl.oclc.org/ooxml/officeDocument/relationships/officeDocument" Target="b.xml"/></Relationships>',
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Id="a" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="a.xml" TargetMode="Other"/></Relationships>',
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Id="a" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" TargetMode="Internal"/></Relationships>'
        ]
    }

    def "content types and relationships charge exactly one node per entry"() {
        given:
        def metadata = new OfficePackageMetadata()
        def limited = new FileInspectionBudgetBuilder().maximumMembers(2).build()

        when:
        metadata."${kind.method}"(xml(kind.document(2)), limited)

        then:
        noExceptionThrown()

        when:
        limited.consumeWork()

        then:
        thrown(FileInspectionBudget.Exceeded)

        where:
        kind << EntryKind.values().toList()
    }

    def "content types and relationships refuse the entry past the work allowance as too complex"() {
        given:
        def metadata = new OfficePackageMetadata()
        def limited = new FileInspectionBudgetBuilder().maximumMembers(2).build()

        when:
        metadata."${kind.method}"(xml(kind.document(3)), limited)

        then:
        def exceeded = thrown(FileInspectionBudget.Exceeded)
        exceeded.result() == FileInspectionResult.TOO_COMPLEX

        where:
        kind << EntryKind.values().toList()
    }

    def "content types and relationships keep actual expanded byte exhaustion distinct from malformed XML"() {
        given:
        def metadata = new OfficePackageMetadata()
        def limited = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        def source = new ByteArrayInputStream(OfficeFileFixtures.utf8(kind.document(2)))

        when:
        metadata."${kind.method}"(limited.expandedStream(source), limited)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.EXPANDED_TOO_LARGE
            limited.remainingExpandedBytes() == 0
            metadata.overrides.isEmpty()
            metadata.mainPart == null
        }

        where:
        kind << EntryKind.values().toList()
    }

    def "the main part of metadata without a main relationship is refused as malformed metadata"() {
        given:
        def metadata = new OfficePackageMetadata()
        metadata.relationships(xml('<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Id="a" Type="urn:other" Target="a.xml"/></Relationships>'), budget)

        when:
        metadata.mainPart()

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid Office package metadata'
    }

    def 'metadata resolves a nonstandard main part and the matching content type for each Office kind'() {
        given:
        def parts = OfficeFileFixtures.parts(format, strict)
        def metadata = new OfficePackageMetadata()
        def kind = OfficeFileDetector.Kind.valueOf(format.name())

        when:
        metadata.contentTypes(budget.expandedStream(new ByteArrayInputStream(parts['[Content_Types].xml'])), budget)
        metadata.relationships(budget.expandedStream(new ByteArrayInputStream(parts['_rels/.rels'])), budget)

        then:
        verifyAll {
            metadata.mainPart().endsWith('/main.xml')
            metadata.matches(kind)
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes() - parts['[Content_Types].xml'].length - parts['_rels/.rels'].length
        }

        where:
        [format, strict] << [OfficeFileFixtures.Format.values().toList(), [true, false]].combinations()
    }

    def "content types accept overrides and defaults and resolve the main part content type by override before extension"() {
        given:
        def metadata = new OfficePackageMetadata()
        metadata.relationships(xml('<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Id="a" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="/docs/Main.XML"/></Relationships>'), budget)

        when:
        metadata.contentTypes(xml('<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + types + '</Types>'), budget)

        then:
        metadata.matches(OfficeFileDetector.Kind.WORD) == expected

        where:
        types                                                                                                                                      || expected
        '<Override PartName="/docs/main.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'      || true
        '<Default Extension="XML" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'                  || true
        '<Default Extension="xml" ContentType="application/octet-stream"/>'                                                                         || false
        '<Default Extension="bin" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'                  || false
        '<Override PartName="/docs/main.xml" ContentType="application/octet-stream"/>' + '<Default Extension="xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>' || false
        '<Override PartName="/docs/main.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>' + '<Default Extension="xml" ContentType="application/octet-stream"/>' || true
        ''                                                                                                                                          || false
    }

    def "a main part without an extension or without any declared content type does not match any kind"() {
        given:
        def metadata = new OfficePackageMetadata()
        metadata.relationships(xml('<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + '<Relationship Id="a" Type="http://purl.oclc.org/ooxml/officeDocument/relationships/officeDocument" Target="main" TargetMode="Internal"/></Relationships>'), budget)
        metadata.contentTypes(xml('<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' + '</Types>'), budget)

        when:
        boolean result = metadata.matches(OfficeFileDetector.Kind.SPREADSHEET)

        then:
        verifyAll {
            !result
            metadata.mainPart() == 'main'
        }
    }

    def 'main XML parsing keeps actual expanded byte exhaustion distinct from malformed XML'() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        byte[] original = parts['letters/main.xml']
        def source = new ByteArrayInputStream(original)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()

        when:
        OfficePackageMetadata.validateMainPart(budget.expandedStream(source), OfficeFileDetector.Kind.WORD)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.EXPANDED_TOO_LARGE
            budget.remainingExpandedBytes() == 0
            source.available() == original.length - 9
        }
    }

    def "main part XML with a wrong root a wrong namespace or an XInclude element is refused as malformed metadata"() {
        when:
        OfficePackageMetadata.validateMainPart(xml(content), OfficeFileDetector.Kind.WORD)

        then:
        def failure = thrown(EOFException)
        failure.message == 'Invalid Office package metadata'

        where:
        content << [
            '<document xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"/>',
            '<workbook xmlns="http://schemas.openxmlformats.org/wordprocessingml/2006/main"/>',
            '<document xmlns="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><x:include xmlns:x="http://www.w3.org/2001/XInclude"/></document>'
        ]
    }

    def "main part XML with the expected root in either namespace is accepted"() {
        when:
        OfficePackageMetadata.validateMainPart(xml('<document xmlns="' + namespace + '"><body/></document>'), OfficeFileDetector.Kind.WORD)

        then:
        noExceptionThrown()

        where:
        namespace << ['http://schemas.openxmlformats.org/wordprocessingml/2006/main', 'http://purl.oclc.org/ooxml/wordprocessingml/main']
    }

    def "main part XML nested exactly to the element depth limit is accepted"() {
        when:
        OfficePackageMetadata.validateMainPart(xml(nested(OfficePackageMetadata.MAXIMUM_ELEMENT_DEPTH)), OfficeFileDetector.Kind.WORD)

        then:
        noExceptionThrown()
    }

    def "main part XML nested one level past the element depth limit is refused as too complex"() {
        when:
        OfficePackageMetadata.validateMainPart(xml(nested(OfficePackageMetadata.MAXIMUM_ELEMENT_DEPTH + 1)), OfficeFileDetector.Kind.WORD)

        then:
        def exceeded = thrown(FileInspectionBudget.Exceeded)
        exceeded.result() == FileInspectionResult.TOO_COMPLEX
    }

    private static String nested(int depth) {
        '<document xmlns="http://schemas.openxmlformats.org/wordprocessingml/2006/main">' +
                '<n>' * (depth - 1) + '</n>' * (depth - 1) + '</document>'
    }

    def 'underlying XML stream I/O failure is preserved instead of becoming a mismatch'() {
        given:
        def failure = new IOException('Cannot read the remaining input')
        def input = new FailingInput(failure)
        def metadata = new OfficePackageMetadata()

        when:
        parser.parse(metadata, input, budget)

        then:
        def observed = thrown(IOException)
        verifyAll {
            observed.is(failure)
            input.failures == 1
            metadata.overrides.isEmpty()
            metadata.mainPart == null
        }

        where:
        parser << Parser.values().toList()
    }

    def "XML that is not well formed or not decodable is refused as malformed metadata"() {
        given:
        def metadata = new OfficePackageMetadata()

        when:
        parser.parse(metadata, new ByteArrayInputStream(content), budget)

        then:
        def failure = thrown(EOFException)
        verifyAll {
            failure.message == 'Invalid Office package metadata'
            metadata.overrides.isEmpty()
            metadata.mainPart == null
        }

        where:
        [parser, content] << [Parser.values().toList(), [OfficeFileFixtures.utf8('<unclosed>'), [60, 84, (byte) 0xc0, 62] as byte[]]].combinations()
    }

    def 'metadata target normalization refuses external authorities, queries, fragments, traversal beyond the package and empty or dot segments, encoded ones included'() {
        given:
        def metadata = new OfficePackageMetadata()
        String relationships = '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="opening" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="' + target + '"/></Relationships>'
        when:
        metadata.relationships(new ByteArrayInputStream(OfficeFileFixtures.utf8(relationships)), budget)

        then:
        thrown(EOFException)
        metadata.mainPart == null

        where:
        target << ['https://example.invalid/main.xml', '//example.invalid/main.xml', '../main.xml', 'main.xml#body', 'main.xml?edition=2', '..', '/..', 'a/../..', 'a/%2e%2e/b', 'a/%2e/b', '%2e%2e/main.xml', 'letters/']
    }

    def 'metadata target normalization keeps names that only start with dots and drops single-dot segments'() {
        given:
        def metadata = new OfficePackageMetadata()
        String relationships = '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="opening" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="' + target + '"/></Relationships>'

        when:
        metadata.relationships(new ByteArrayInputStream(OfficeFileFixtures.utf8(relationships)), budget)

        then:
        metadata.mainPart == expected

        where:
        target                || expected
        '.letters/main.xml'   || '.letters/main.xml'
        '..letters/main.xml'  || '..letters/main.xml'
        'letters/.a/./b.xml'  || 'letters/.a/b.xml'
    }

    def "keys lower case ASCII letters only and keep other characters and already lower case text unchanged"() {
        when:
        String key = OfficePackageMetadata.key(value)

        then:
        key == expected

        where:
        value        || expected
        'abc'        || 'abc'
        'ABC'        || 'abc'
        'a/B.Xml'    || 'a/b.xml'
        'ÄB'         || 'Äb'
        ''           || ''
    }

    private static ByteArrayInputStream xml(String content) {
        new ByteArrayInputStream(OfficeFileFixtures.utf8(content))
    }

    private static class FailingInput extends InputStream {
        private final IOException failure
        int failures

        FailingInput(IOException failure) { this.failure = failure }

        @Override int read() throws IOException {
            failures++
            throw failure
        }
    }

    private enum Parser {
        CONTENT_TYPES, RELATIONSHIPS, MAIN

        void parse(OfficePackageMetadata metadata, InputStream input, FileInspectionBudget budget) {
            switch (this) {
                case CONTENT_TYPES:
                    metadata.contentTypes(input, budget)
                    break
                case RELATIONSHIPS:
                    metadata.relationships(input, budget)
                    break
                case MAIN:
                    OfficePackageMetadata.validateMainPart(input, OfficeFileDetector.Kind.WORD)
                    break
            }
        }
    }

    private enum EntryKind {
        CONTENT_TYPES('contentTypes'),
        RELATIONSHIPS('relationships')

        final String method

        EntryKind(String method) { this.method = method }

        String document(int count) {
            switch (this) {
                case CONTENT_TYPES:
                    return '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' +
                            (1..count).collect { "<Default Extension=\"e${it}\" ContentType=\"x\"/>" }.join() + '</Types>'
                case RELATIONSHIPS:
                    return '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
                            (1..count).collect { "<Relationship Id=\"r${it}\" Type=\"urn:other\"/>" }.join() + '</Relationships>'
            }
        }
    }
}
