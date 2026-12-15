package org.libprunus.document.text

import static org.libprunus.document.text.TextInputFormat.*

import spock.lang.Specification

class TextInputFormatSpec extends Specification {
    def 'recognizes only the final supported suffix with ASCII case folding'() {
        when:
        def format = TextInputFormat.fromOriginalName(name)

        then:
        format == expected

        where:
        name                || expected
        'notes.tXt'         || TXT
        'notes.txt.MD'      || MARKDOWN
        '.dOcX'             || DOCX
        'macros.DocM'       || DOCM
        'notes.docm.'       || UNSUPPORTED
        'notes.docx.'       || UNSUPPORTED
        'notes.txt '        || UNSUPPORTED
        'notes.md/more'     || UNSUPPORTED
        'notes.ＭＤ'        || UNSUPPORTED
        'notes.ｍd'         || UNSUPPORTED
        'txt'               || UNSUPPORTED
        ''                  || UNSUPPORTED
    }
}
