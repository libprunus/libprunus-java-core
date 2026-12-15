package org.libprunus.document.word.markdown.content

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFFootnote
import org.apache.poi.xwpf.usermodel.XWPFFootnotes
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFtnEdn
import spock.lang.Specification

class MarkdownFootnoteStoreSpec extends Specification {

    private XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    def 'footnotes of a document without any are numbered from one as normal footnotes and the part is made once'() {
        given:
        MarkdownFootnoteStore store = new MarkdownFootnoteStore(document)

        when:
        List<XWPFFootnote> created = [store.create(), store.create(), store.create()]

        then:
        verifyAll {
            created*.id == [1G, 2G, 3G]
            created*.CTFtnEdn*.type.toSet() == [STFtnEdn.NORMAL] as Set
            document.footnotes*.id == [1G, 2G, 3G]
            document.relations.count { it instanceof XWPFFootnotes } == 1
        }
    }

    def 'footnotes of a document that holds none are not made before the first one is asked for'() {
        when:
        new MarkdownFootnoteStore(document)

        then:
        document.footnotes.isEmpty()
    }

    def 'footnotes added to a document that already holds some continue after the highest id and leave the existing ones'() {
        given:
        document.createFootnote()
        document.createFootnote()
        List<BigInteger> existing = document.footnotes*.id
        BigInteger highest = existing.max()
        MarkdownFootnoteStore store = new MarkdownFootnoteStore(document)

        when:
        XWPFFootnote first = store.create()
        XWPFFootnote second = store.create()

        then:
        verifyAll {
            [first.id, second.id] == [highest + 1G, highest + 2G]
            document.footnotes*.id == existing + [highest + 1G, highest + 2G]
        }
    }
}
