package org.libprunus.document.word.structure.content

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.xmlbeans.XmlCursor
import org.apache.xmlbeans.XmlObject
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.template.fixture.NestedControls
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP
import spock.lang.Specification

class WordMarkersSpec extends Specification {

    private static final String WORD_NAMESPACE = OpenedDocuments.WORD_NAMESPACE

    private final List<XWPFDocument> opened = []

    def cleanup() {
        opened*.close()
    }

    private CTP paragraphOf(String children) {
        XWPFDocument document = new XWPFDocument()
        opened << document
        XWPFParagraph paragraph = document.createParagraph()
        OpenedDocuments.appendToParagraph(paragraph, children)
        paragraph.CTP
    }

    private static XmlObject elementOf(String xml) {
        XmlObject document = XmlObject.Factory.parse("<w:wrapper xmlns:w=\"${WORD_NAMESPACE}\">${xml}</w:wrapper>".toString())
        XmlCursor cursor = document.newCursor()
        try {
            cursor.toFirstChild()
            cursor.toFirstChild()
            cursor.object
        } finally {
            cursor.close()
        }
    }

    def 'a marker inside a container the library does not walk is found'() {
        expect:
        WordMarkers.inUnsupportedContainer(paragraphOf(children)) == expected

        where:
        children                                                                                                                  || expected
        '<w:r><w:pict><w:txbxContent><w:p><w:r><w:t>{{a}}</w:t></w:r></w:p></w:txbxContent></w:pict></w:r>'                     || true
        '<w:r><w:pict><w:txbxContent><w:p><w:r><w:t>plain</w:t></w:r></w:p></w:txbxContent></w:pict></w:r>'                     || false
        '<w:ins w:id="1"><w:r><w:t>{{a}}</w:t></w:r></w:ins>'                                                                   || true
        '<w:ins w:id="1"><w:r><w:t>plain</w:t></w:r></w:ins>'                                                                   || false
        '<w:ins w:id="1"><w:r><w:t>see {{a}}</w:t></w:r></w:ins>'                                                               || true
        '<w:del w:id="1"><w:r><w:t>{{a}}</w:t></w:r></w:del>'                                                                   || true
        '<w:del w:id="1"><w:r><w:t>plain</w:t></w:r></w:del>'                                                                   || false
        '<w:smartTag w:uri="u" w:element="e"><w:r><w:t>{{a}}</w:t></w:r></w:smartTag>'                                          || true
        '<w:smartTag w:uri="u" w:element="e"><w:r><w:t>plain</w:t></w:r></w:smartTag>'                                          || false
        '<w:hyperlink><w:sdt><w:sdtContent><w:r><w:t>{{a}}</w:t></w:r></w:sdtContent></w:sdt></w:hyperlink>'                     || true
        '<w:hyperlink><w:sdt><w:sdtContent><w:r><w:t>plain</w:t></w:r></w:sdtContent></w:sdt></w:hyperlink>'                     || false
    }

    def 'a marker in any element that is not a run of the paragraph, a link or an inline control is found whatever the element is'() {
        expect:
        WordMarkers.inUnsupportedContainer(paragraphOf(children)) == expected

        where:
        children                                                                                                                                            || expected
        '<w:fldSimple w:instr=" MERGEFIELD x "><w:r><w:t>{{a}}</w:t></w:r></w:fldSimple>'                                                                  || true
        '<w:fldSimple w:instr=" MERGEFIELD x "><w:r><w:t>plain</w:t></w:r></w:fldSimple>'                                                                  || false
        '<w:customXml w:element="section"><w:r><w:t>{{a}}</w:t></w:r></w:customXml>'                                                                       || true
        '<w:dir w:val="rtl"><w:r><w:t>{{a}}</w:t></w:r></w:dir>'                                                                                           || true
        '<w:bdo w:val="rtl"><w:r><w:t>{{a}}</w:t></w:r></w:bdo>'                                                                                           || true
        '<w:moveFrom w:id="1"><w:r><w:t>{{a}}</w:t></w:r></w:moveFrom>'                                                                                    || true
        '<w:moveTo w:id="1"><w:r><w:t>{{a}}</w:t></w:r></w:moveTo>'                                                                                        || true
        '<w:r><w:ruby><w:rubyBase><w:r><w:t>{{a}}</w:t></w:r></w:rubyBase></w:ruby></w:r>'                                                                 || true
        '<w:r><mc:AlternateContent xmlns:mc="urn:other"><mc:Choice><w:pict><w:txbxContent><w:p><w:r><w:t>{{a}}</w:t></w:r></w:p></w:txbxContent></w:pict></mc:Choice></mc:AlternateContent></w:r>' || true
        '<w:r><w:drawing><w:txbxContent><w:p><w:r><w:t>plain</w:t></w:r></w:p></w:txbxContent></w:drawing></w:r>'                                         || false
        '<w:sdt><w:sdtContent><w:ins w:id="1"><w:r><w:t>{{a}}</w:t></w:r></w:ins></w:sdtContent></w:sdt>'                                                 || true
        '<w:sdt><w:sdtContent><w:hyperlink><w:sdt><w:sdtContent><w:r><w:t>{{a}}</w:t></w:r></w:sdtContent></w:sdt></w:hyperlink></w:sdtContent></w:sdt>'   || true
        '<w:sdt><w:sdtPr><w:alias w:val="{{a}}"/></w:sdtPr><w:sdtContent><w:r><w:t>plain</w:t></w:r></w:sdtContent></w:sdt>'                             || false
        '<w:hyperlink><w:ins w:id="1"><w:r><w:t>{{a}}</w:t></w:r></w:ins></w:hyperlink>'                                                                   || true
        '<w:r><w:t>{{a}}</w:t></w:r><w:sdt><w:sdtContent><w:hyperlink><w:r><w:t>{{b}}</w:t></w:r></w:hyperlink></w:sdtContent></w:sdt>'                    || false
    }

    def 'text the walk covers is not a marker in an unsupported container'() {
        expect:
        !WordMarkers.inUnsupportedContainer(paragraphOf(children))

        where:
        children << [
            '<w:r><w:t>{{a}}</w:t></w:r>',
            '<w:hyperlink><w:r><w:t>{{a}}</w:t></w:r></w:hyperlink>',
            '<w:sdt><w:sdtContent><w:r><w:t>{{a}}</w:t></w:r></w:sdtContent></w:sdt>',
            '<w:hyperlink><w:r><w:t>x</w:t></w:r></w:hyperlink><w:sdt><w:sdtContent><w:r><w:t>{{a}}</w:t></w:r></w:sdtContent></w:sdt>',
            '<w:hyperlink><w:hyperlink><w:r><w:t>x</w:t></w:r></w:hyperlink></w:hyperlink>',
            '<w:r><w:t>{{a}}</w:t></w:r><w:ins w:id="1"><w:r><w:t>plain</w:t></w:r></w:ins>',
            '<x:ins xmlns:x="urn:other"><x:t>{{a}}</x:t></x:ins>',
            '<w:ins w:id="1"><w:r><w:t>a \\{{b}}</w:t></w:r></w:ins>',
            '<w:ins w:id="1"><w:r><w:t xml:space="preserve">{ {a}}</w:t></w:r></w:ins>',
            '<w:r><w:delText>a \\{{b}}</w:delText></w:r>'
        ]
    }

    def 'a marker in deleted text, in field instructions or in a deleted field instruction is a marker in an unsupported container'() {
        expect:
        WordMarkers.inUnsupportedContainer(paragraphOf(children))

        where:
        children << ['delText', 'instrText', 'delInstrText'].collectMany { element ->
            ["<w:r><w:${element}>{{a}}</w:${element}></w:r>".toString(),
             "<w:ins w:id=\"1\"><w:r><w:${element}>{</w:${element}></w:r><w:r><w:${element}>{a}}</w:${element}></w:r></w:ins>".toString()]
        }
    }

    def 'the text of one container is read as a whole and no text is carried from one container to the next'() {
        expect:
        WordMarkers.inUnsupportedContainer(paragraphOf(children)) == expected

        where:
        children                                                                                                                       || expected
        '<w:ins w:id="1"><w:r><w:t>{</w:t></w:r><w:r><w:t>{a}}</w:t></w:r></w:ins>'                                                   || true
        '<w:ins w:id="1"><w:r><w:t>{</w:t></w:r></w:ins><w:ins w:id="2"><w:r><w:t>{a}}</w:t></w:r></w:ins>'                         || false
        '<w:ins w:id="1"><w:r><w:t>plain</w:t></w:r></w:ins><w:del w:id="2"><w:r><w:t>{{a}}</w:t></w:r></w:del>'                    || true
        '<w:ins w:id="1"><w:del w:id="2"><w:r><w:t>{{a}}</w:t></w:r></w:del></w:ins>'                                                || true
        '<w:ins w:id="1"><w:r><w:t>a</w:t></w:r></w:ins><w:r><w:t>{{b}}</w:t></w:r>'                                                 || false
    }

    def 'content a marker may sit in anywhere, not only in what the walk leaves out, is read from its root element on'() {
        expect:
        WordMarkers.inUnwalkedContent(elementOf(xml)) == expected

        where:
        xml                                                                                                              || expected
        '<w:customXml w:element="a"><w:p><w:r><w:t>{{a}}</w:t></w:r></w:p></w:customXml>'                              || true
        '<w:customXml w:element="a"><w:p><w:r><w:t>plain</w:t></w:r></w:p></w:customXml>'                              || false
        '<w:customXml w:element="a"><w:p><w:r><w:t>\\{{a}}</w:t></w:r></w:p></w:customXml>'                            || false
        '<w:customXml w:element="a"><w:p><w:r><w:t>{</w:t></w:r><w:r><w:t>{a}}</w:t></w:r></w:p></w:customXml>'        || true
        '<w:p><w:r><w:t>{{a}}</w:t></w:r></w:p>'                                                                       || true
        '<w:p><w:r><w:delText>{{a}}</w:delText></w:r></w:p>'                                                           || true
        '<w:bookmarkStart w:id="1" w:name="mark"/>'                                                                    || false
        '<w:customXml w:element="a"/>'                                                                                 || false
    }

    def 'an inline content control is a container only when controls are asked for and its escaped braces are no marker'() {
        expect:
        WordMarkers.inInlineControl(paragraphOf(children)) == expected

        where:
        children                                                                                                  || expected
        '<w:sdt><w:sdtContent><w:r><w:t>{{a}}</w:t></w:r></w:sdtContent></w:sdt>'                                || true
        '<w:sdt><w:sdtContent><w:r><w:t>plain \\{{a}}</w:t></w:r></w:sdtContent></w:sdt>'                       || false
        '<w:r><w:t>{{a}}</w:t></w:r><w:sdt><w:sdtContent><w:r><w:t>plain</w:t></w:r></w:sdtContent></w:sdt>'    || false
        '<w:ins w:id="1"><w:r><w:t>{{a}}</w:t></w:r></w:ins>'                                                   || false
        '<w:sdt><w:sdtContent><w:hyperlink><w:r><w:t>{{a}}</w:t></w:r></w:hyperlink></w:sdtContent></w:sdt>'    || true
        '<w:sdt><w:sdtContent><w:sdt><w:sdtContent><w:r><w:t>{{a}}</w:t></w:r></w:sdtContent></w:sdt></w:sdtContent></w:sdt>' || true
        '<w:sdt><w:sdtContent><w:r><w:t>{</w:t></w:r></w:sdtContent></w:sdt><w:sdt><w:sdtContent><w:r><w:t>{a}}</w:t></w:r></w:sdtContent></w:sdt>' || false
    }

    def 'a marker at the bottom of inline content controls nested far deeper than a call stack allows is found without exhausting the stack'() {
        given:
        XWPFDocument document = new XWPFDocument()
        XWPFParagraph paragraph = NestedControls.inline(document, NestedControls.DEPTH, text)

        expect:
        WordMarkers.inInlineControl(paragraph.CTP) == expected

        cleanup:
        document.close()

        where:
        text      || expected
        '{{a}}'   || true
        'plain'   || false
    }
}
