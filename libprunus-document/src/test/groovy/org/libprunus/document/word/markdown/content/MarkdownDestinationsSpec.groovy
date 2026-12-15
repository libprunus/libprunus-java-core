package org.libprunus.document.word.markdown.content

import spock.lang.Specification

class MarkdownDestinationsSpec extends Specification {

    def 'a destination is percent-encoded as CommonMark does and an escape that is already complete stays'() {
        expect:
        MarkdownDestinations.encoded(destination) == expected

        where:
        destination                    || expected
        ''                             || ''
        'https://example.org/a?x=1&y=2#top' || 'https://example.org/a?x=1&y=2#top'
        'javascript:alert(1)'          || 'javascript:alert(1)'
        'app-link:open_item~7.x'       || 'app-link:open_item~7.x'
        'a b'                          || 'a%20b'
        'a<b>"c"'                      || 'a%3Cb%3E%22c%22'
        'a[b]'                         || 'a%5Bb%5D'
        'a\\b'                         || 'a%5Cb'
        'café'                    || 'caf%C3%A9'
        'smile😀'            || 'smile%F0%9F%98%80'
        '100%'                         || '100%25'
        '%4'                           || '%254'
        '%zz'                          || '%25zz'
        '%١٢'                || '%25%D9%A1%D9%A2'
        '%41%2f%2F'                    || '%41%2f%2F'
        '%414'                         || '%414'
        '%4z'                          || '%254z'
        '%/0'                          || '%25/0'
        '%:0'                          || '%25:0'
        '%@0'                          || '%25@0'
        '%G0'                          || '%25G0'
        '%g0'                          || '%25g0'
        '%`0'                          || '%25%600'
        '%fF'                          || '%fF'
        '%aA'                          || '%aA'
        'Zz09'                         || 'Zz09'
        '`'                            || '%60'
        '/'                            || '/'
        '@'                            || '@'
        '{|}'                          || '%7B%7C%7D'
    }

    def 'every encoded destination is accepted as a relationship target by the package'() {
        given:
        org.apache.poi.xwpf.usermodel.XWPFDocument document = new org.apache.poi.xwpf.usermodel.XWPFDocument()

        when:
        def relationship = document.getPackagePart().addExternalRelationship(MarkdownDestinations.encoded(destination), 'http://example.org/type')

        then:
        relationship.targetURI.toASCIIString() == MarkdownDestinations.encoded(destination)

        cleanup:
        document.close()

        where:
        destination << ['a b', 'a[b]', 'x\\y', 'café', '100%', '<>', '"', '{}|^`']
    }
}
