package org.libprunus.document.word

import javax.xml.namespace.QName
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.libprunus.document.word.fixture.OpenedDocuments
import spock.lang.Specification

class WordElementSpec extends Specification {

    private static final String WORD_NAMESPACE = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'

    private final List<XWPFDocument> opened = []

    def cleanup() {
        opened*.close()
    }

    private XWPFParagraph paragraphOf(String children) {
        XWPFDocument document = new XWPFDocument()
        opened << document
        XWPFParagraph paragraph = document.createParagraph()
        OpenedDocuments.appendToParagraph(paragraph, children)
        paragraph
    }

    def 'an element is known by its local name in the word namespace and by nothing else'() {
        expect:
        WordElement.of(new QName(namespace, localName)) == expected

        where:
        namespace      | localName   || expected
        WORD_NAMESPACE | 'r'         || WordElement.RUN
        WORD_NAMESPACE | 't'         || WordElement.TEXT
        WORD_NAMESPACE | 'sdt'       || WordElement.CONTROL
        WORD_NAMESPACE | 'sdtContent' || WordElement.CONTROL_CONTENT
        WORD_NAMESPACE | 'hyperlink' || WordElement.HYPERLINK
        WORD_NAMESPACE | 'customXml' || WordElement.OTHER
        'urn:other'    | 't'         || WordElement.OTHER
        'urn:other'    | 'r'         || WordElement.OTHER
    }

    def 'a paragraph holds only text when it has nothing but properties, text runs, spelling marks and bookmarks'() {
        expect:
        WordElement.holdsOnlyText(paragraphOf(children).CTP) == expected

        where:
        children                                                                                                                             || expected
        ''                                                                                                                                   || true
        '<w:pPr><w:jc w:val="left"/></w:pPr><w:r><w:rPr><w:b/></w:rPr><w:t>text</w:t></w:r>'                                               || true
        '<w:bookmarkStart w:id="1" w:name="mark"/><w:proofErr w:type="spellStart"/><w:r><w:t>a</w:t></w:r><w:bookmarkEnd w:id="1"/>'      || true
        '<w:r><w:lastRenderedPageBreak/><w:t>a</w:t></w:r>'                                                                                 || true
        '<w:r/>'                                                                                                                             || true
        '<w:r><w:drawing/></w:r>'                                                                                                            || false
        '<w:r><w:t>a</w:t><w:tab/></w:r>'                                                                                                    || false
        '<w:r><w:br/></w:r>'                                                                                                                 || false
        '<w:r><x:t xmlns:x="urn:other">a</x:t></w:r>'                                                                                       || false
        '<w:r><w:t>a</w:t></w:r><w:r><w:drawing/></w:r>'                                                                                    || false
        '<w:hyperlink><w:r><w:t>a</w:t></w:r></w:hyperlink>'                                                                                || false
        '<w:sdt><w:sdtContent><w:r><w:t>a</w:t></w:r></w:sdtContent></w:sdt>'                                                               || false
        '<w:ins w:id="1"><w:r><w:t>a</w:t></w:r></w:ins>'                                                                                   || false
        '<w:fldSimple w:instr=" DATE "><w:r><w:t>a</w:t></w:r></w:fldSimple>'                                                               || false
        '<x:r xmlns:x="urn:other"/>'                                                                                                         || false
    }
}
