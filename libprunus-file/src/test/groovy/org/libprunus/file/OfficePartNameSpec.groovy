package org.libprunus.file

import spock.lang.Specification

class OfficePartNameSpec extends Specification {
    private static OfficePackageRefusal refusalOf(Closure body) {
        try {
            body.call()
            null
        } catch (OfficePackageAbort stopped) {
            ((OfficePackageInspection.Rejected) stopped.result()).reason()
        }
    }

    def "names the three fixed parts and the folded content types identity"() {
        expect:
        verifyAll {
            OfficePartName.CONTENT_TYPES == '[Content_Types].xml'
            OfficePartName.CONTENT_TYPES_IDENTITY == '[content_types].xml'
            OfficePartName.ROOT_RELATIONSHIPS == '_rels/.rels'
        }
    }

    def "partUri roots the member name and refuses a name that is not a URI"() {
        expect:
        OfficePartName.partUri('letters/main.xml') == new URI('/letters/main.xml')
        refusalOf { OfficePartName.partUri('a b') } == OfficePackageRefusal.AMBIGUOUS_MEMBER
    }

    def "parseUri parses a value or refuses with the reason it was given"() {
        expect:
        OfficePartName.parseUri('https://example.org/a', OfficePackageAbort.FORMAT) == new URI('https://example.org/a')
        refusalOf { OfficePartName.parseUri('a b', OfficePackageContentTypes.UNREADABLE_CONTENT_TYPES) } == OfficePackageRefusal.XML_UNREADABLE
        refusalOf { OfficePartName.parseUri('a b', OfficePackageAbort.FORMAT) } == OfficePackageRefusal.FORMAT
    }

    def "recognises relationship parts only by a rels directory and the final extension"() {
        expect:
        OfficePartName.isRelationships(identity) == expected

        where:
        identity                       || expected
        '_rels/.rels'                  || true
        'letters/_rels/main.xml.rels'  || true
        'a.rels'                       || false
        'x_rels/a.rels'                || false
        '_relsx/a.rels'                || false
        'letters/_rels/main.xml'       || false
        'a.rel'                        || false
        'a.rels.xml'                   || false
        ''                             || false
    }

    def "a part is any member that is neither the content types part nor a relationships part"() {
        expect:
        OfficePartName.isPart(identity) == expected

        where:
        identity                       || expected
        'letters/main.xml'             || true
        'a.rels'                       || true
        '[content_types].xml'          || false
        '_rels/.rels'                  || false
        'letters/_rels/main.xml.rels'  || false
    }

    def "foldAsciiCase folds only the ASCII capitals and returns an already folded value unchanged"() {
        expect:
        OfficePartName.foldAsciiCase(value) == folded

        where:
        value        || folded
        'Letters/A'  || 'letters/a'
        'letters/a'  || 'letters/a'
        'ÀÉ%3A'      || 'ÀÉ%3a'
        ''           || ''
        '@[`{'       || '@[`{'
    }

    def "relationshipsFor places the relationships part beside its source in a rels directory"() {
        expect:
        OfficePartName.relationshipsFor(source) == relationships

        where:
        source              || relationships
        'main.xml'          || '_rels/main.xml.rels'
        'letters/main.xml'  || 'letters/_rels/main.xml.rels'
        'a/b/c.xml'         || 'a/b/_rels/c.xml.rels'
    }

    def "relationshipSource inverts relationshipsFor for every source"() {
        expect:
        OfficePartName.relationshipSource(OfficePartName.relationshipsFor(source)) == source

        where:
        source << ['main.xml', 'letters/main.xml', 'a/b/c.xml', 'a.rels.xml']
    }

    def "relationshipSource refuses a relationships part without a source name"() {
        expect:
        refusalOf { OfficePartName.relationshipSource(relationships) } == OfficePackageRefusal.RELATIONSHIPS_UNREADABLE

        where:
        relationships << ['_rels/.rels', 'a/_rels/.rels']
    }

    def "relationshipSource accepts a one character source name"() {
        expect:
        OfficePartName.relationshipSource('_rels/a.rels') == 'a'
        OfficePartName.relationshipSource('d/_rels/a.rels') == 'd/a'
    }
}
