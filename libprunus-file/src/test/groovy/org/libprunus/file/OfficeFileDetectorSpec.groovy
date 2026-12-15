package org.libprunus.file

import spock.lang.Specification

class OfficeFileDetectorSpec extends Specification {
    private static final String TRANSITIONAL_RELATIONSHIPS = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
    private static final String STRICT_RELATIONSHIPS = 'http://purl.oclc.org/ooxml/officeDocument/relationships'

    def 'each kind owns its transitional namespace under the literal package URI'() {
        expect:
        kind.transitionalNamespace() == namespace

        where:
        kind                                       || namespace
        OfficeFileDetector.Kind.WORD               || 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'
        OfficeFileDetector.Kind.SPREADSHEET        || 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
        OfficeFileDetector.Kind.PRESENTATION       || 'http://schemas.openxmlformats.org/presentationml/2006/main'
    }

    def 'a kind recognizes only its own transitional and strict main namespaces'() {
        expect:
        kind.isMainNamespace(namespace) == member

        where:
        kind                                 | namespace                                                     || member
        OfficeFileDetector.Kind.WORD         | 'http://schemas.openxmlformats.org/wordprocessingml/2006/main' || true
        OfficeFileDetector.Kind.WORD         | 'http://purl.oclc.org/ooxml/wordprocessingml/main'             || true
        OfficeFileDetector.Kind.WORD         | 'http://purl.oclc.org/ooxml/wordprocessingml/main/'            || false
        OfficeFileDetector.Kind.WORD         | 'http://purl.oclc.org/ooxml/wordprocessingml/Main'             || false
        OfficeFileDetector.Kind.WORD         | 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'    || false
        OfficeFileDetector.Kind.WORD         | TRANSITIONAL_RELATIONSHIPS                                     || false
        OfficeFileDetector.Kind.WORD         | ''                                                             || false
        OfficeFileDetector.Kind.WORD         | null                                                           || false
        OfficeFileDetector.Kind.SPREADSHEET  | 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'    || true
        OfficeFileDetector.Kind.SPREADSHEET  | 'http://purl.oclc.org/ooxml/spreadsheetml/main'                || true
        OfficeFileDetector.Kind.SPREADSHEET  | 'http://purl.oclc.org/ooxml/wordprocessingml/main'             || false
        OfficeFileDetector.Kind.PRESENTATION | 'http://schemas.openxmlformats.org/presentationml/2006/main'   || true
        OfficeFileDetector.Kind.PRESENTATION | 'http://purl.oclc.org/ooxml/presentationml/main'               || true
        OfficeFileDetector.Kind.PRESENTATION | 'http://schemas.openxmlformats.org/presentationml/2006/main/'  || false
    }

    def 'a relationship type is a relationship namespace, a slash and the role, never the namespace alone'() {
        expect:
        OfficeOpc.isRelationshipType(type, role) == matches

        where:
        type                                                       | role           || matches
        TRANSITIONAL_RELATIONSHIPS + '/hyperlink'                  | 'hyperlink'    || true
        STRICT_RELATIONSHIPS + '/hyperlink'                        | 'hyperlink'    || true
        TRANSITIONAL_RELATIONSHIPS + '/officeDocument'             | 'officeDocument' || true
        TRANSITIONAL_RELATIONSHIPS                                 | 'hyperlink'    || false
        TRANSITIONAL_RELATIONSHIPS                                 | ''             || false
        TRANSITIONAL_RELATIONSHIPS + '/hyperlinks'                 | 'hyperlink'    || false
        TRANSITIONAL_RELATIONSHIPS + '/hyperlink/'                 | 'hyperlink'    || false
        TRANSITIONAL_RELATIONSHIPS + '/Hyperlink'                  | 'hyperlink'    || false
        TRANSITIONAL_RELATIONSHIPS + '/styles'                     | 'hyperlink'    || false
        'http://schemas.openxmlformats.org/package/2006/relationships/hyperlink' | 'hyperlink' || false
        'http://purl.oclc.org/ooxml/officeDocument/relationships2/hyperlink'     | 'hyperlink' || false
    }

    def 'the attribute namespaces of relationship identifiers stay apart from the relationship type bases'() {
        expect:
        verifyAll {
            OfficeOpc.OFFICE_RELATIONSHIPS_NAMESPACE == TRANSITIONAL_RELATIONSHIPS
            !OfficeOpc.OFFICE_RELATIONSHIPS_NAMESPACE.endsWith('/')
            !OfficeOpc.isRelationshipType(OfficeOpc.OFFICE_RELATIONSHIPS_NAMESPACE, 'relationships')
        }
    }
}
