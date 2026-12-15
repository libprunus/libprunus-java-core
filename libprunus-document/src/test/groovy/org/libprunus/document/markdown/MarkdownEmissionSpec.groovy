package org.libprunus.document.markdown

import static org.libprunus.document.markdown.MarkdownEmission.Mode.*

import spock.lang.Specification

class MarkdownEmissionSpec extends Specification {
    def 'a #mode fragment uses its own escape rules and preserves neighboring source'() {
        given:
        def fragments = []
        def writer = new MarkdownEmission.Writer({ fragments.add(it) })
        if (table) MarkdownEmission.Control.ENTER_TABLE.append(writer)
        writer.append(prefix)
        def fragment = new MarkdownEmission.Fragment(value, new MarkdownLiteralProjection.Range(0, value.length()), mode, true)

        when:
        fragment.append(writer)
        writer.append(suffix)
        writer.finish()

        then:
        verifyAll {
            fragments.join() == prefix + expected + suffix
            !fragments.isEmpty()
            fragments.every { !it.isEmpty() }
        }

        where:
        mode         | table | prefix | value                     | suffix || expected
        TEXT         | false | ''     | '  *note\t\r\n ~~  '      | ''     || '&#32;&#32;\\*note&#9;&#13;\\\n&#32;\\~\\~&#32;&#32;'
        TEXT         | false | 'x'    | ' note  '                 | 'end'  || ' note  '
        TEXT         | false | 'x'    | ' note  '                 | '~end' || ' note&#32;&#32;'
        TEXT         | false | 'x'    | '   '                     | '_end' || '&#32;&#32;&#32;'
        TEXT         | false | 'x'    | ' note '                  | '\n'   || ' note&#32;'
        TEXT         | false | 'x'    | ' note '                  | '\\\n' || ' note&#32;'
        TEXT         | false | 'x'    | '\uFEFF'                  | ''     || '&#65279;'
        RAW          | false | 'x'    | '<tag>&|*'                | ''     || '<tag>&|*'
        HTML         | false | ''     | '<a /:@. \t\r\n>|&=*'     | ''     || '&lt;a&#32;/:@.&#32;&#9;&#13;&#10;&gt;|&amp;\\=\\*'
        HTML         | true  | ''     | '<>&|'                    | ''     || '&lt;&gt;&amp;&#124;'
        DESTINATION  | true  | ''     | '/<&>|"\\\r\n'            | ''     || '/&lt;&amp;&gt;&#124;"\\\\&#13;&#10;'
        DESTINATION  | false | ''     | '/folder|entry'           | ''     || '/folder|entry'
        TITLE        | false | ''     | '"quoted" & | café'       | ''     || '&quot;quoted&quot; &amp; | café'
        CODE         | true  | '`'    | 'a|b'                     | '`'    || 'a\\|b'
        CODE         | false | '`'    | 'a|b'                     | '`'    || 'a|b'
    }
}
