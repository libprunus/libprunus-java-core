package org.libprunus.document.word.template

import static org.libprunus.document.word.fixture.OpenedDocuments.appendToParagraph
import static org.libprunus.document.word.fixture.OpenedDocuments.open
import static org.libprunus.document.word.fixture.OpenedDocuments.write

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.template.fixture.NestedControls
import spock.lang.Specification

class WordUnitsSpec extends Specification {

    private static XWPFParagraph hostOf(XWPFDocument document) {
        document.paragraphs.first()
    }

    private static String textOfHost(XWPFDocument document) {
        hostOf(document).CTP.xmlText().replaceAll('<[^>]*>', '|').replaceAll('\\|+', '|')
    }

    def 'a paragraph without inline content controls is its own whole unit and restoring changes nothing'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('plain').build())
        String before = hostOf(document).CTP.xmlText()

        when:
        WordUnits units = WordUnits.of(hostOf(document))
        units.restore(new MarkdownTemplateLinks())

        then:
        verifyAll {
            units.units()*.role() == [WordUnits.Role.WHOLE]
            units.units()[0].paragraph().is(hostOf(document))
            hostOf(document).CTP.xmlText() == before
        }

        cleanup:
        document.close()
    }

    def 'a paragraph with an inline content control is cut into the stretch before it, its content and the stretch after it'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().inlineContentControl('Dear ', 'name', '!').build())

        when:
        WordUnits units = WordUnits.of(hostOf(document))

        then:
        verifyAll {
            units.units()*.role() == [WordUnits.Role.STRETCH, WordUnits.Role.CONTROL_CONTENT, WordUnits.Role.STRETCH]
            units.units()*.paragraph()*.text == ['Dear ', 'name', '!']
            hostOf(document).runs*.text() == ['Dear ', '!']
        }

        cleanup:
        document.close()
    }

    def 'text changed in the units is put back in place around the controls'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().inlineContentControl('Dear ', 'name', '!').build())
        WordUnits units = WordUnits.of(hostOf(document))
        units.units()[0].paragraph().runs[0].setText('Hello ', 0)
        units.units()[1].paragraph().runs[0].setText('Nora', 0)
        units.units()[2].paragraph().runs[0].setText('?', 0)

        when:
        units.restore(new MarkdownTemplateLinks())

        then:
        verifyAll {
            textOfHost(document).contains('|Hello |')
            textOfHost(document).indexOf('Hello ') < textOfHost(document).indexOf('Nora')
            textOfHost(document).indexOf('Nora') < textOfHost(document).indexOf('?')
            !textOfHost(document).contains('Dear')
            !textOfHost(document).contains('name')
            !textOfHost(document).contains('!')
            hostOf(document).CTP.sizeOfSdtArray() == 1
            hostOf(document).CTP.sizeOfRArray() == 2
        }

        cleanup:
        document.close()
    }

    def 'a control at the start or the end of a paragraph leaves no empty stretch and the paragraph properties stay in place'() {
        given:
        XWPFDocument source = new XWPFDocument()
        XWPFParagraph paragraph = source.createParagraph()
        paragraph.setStyle('Quote')
        paragraph.CTP.addNewSdt().addNewSdtContent().addNewR().addNewT().setStringValue('only')
        XWPFDocument document = open(write(source))

        when:
        WordUnits units = WordUnits.of(hostOf(document))
        units.units()[0].paragraph().runs[0].setText('changed', 0)
        units.restore(new MarkdownTemplateLinks())

        then:
        verifyAll {
            units.units()*.role() == [WordUnits.Role.CONTROL_CONTENT]
            hostOf(document).style == 'Quote'
            textOfHost(document).contains('changed')
        }

        cleanup:
        source.close()
        document.close()
    }

    def 'controls nested in a control are cut in document order'() {
        given:
        XWPFDocument source = new XWPFDocument()
        def outer = source.createParagraph().CTP.addNewSdt().addNewSdtContent()
        outer.addNewR().addNewT().setStringValue('a')
        outer.addNewSdt().addNewSdtContent().addNewR().addNewT().setStringValue('b')
        outer.addNewR().addNewT().setStringValue('c')
        XWPFDocument document = open(write(source))

        expect:
        WordUnits.of(hostOf(document)).units()*.paragraph()*.text == ['a', 'b', 'c']
        WordUnits.of(hostOf(document)).units()*.role().every { it == WordUnits.Role.CONTROL_CONTENT }

        cleanup:
        source.close()
        document.close()
    }

    def 'a control without content gives no unit'() {
        given:
        XWPFDocument source = new XWPFDocument()
        source.createParagraph().CTP.addNewSdt()
        XWPFDocument document = open(write(source))

        expect:
        WordUnits.of(hostOf(document)).units().isEmpty()

        cleanup:
        source.close()
        document.close()
    }

    def 'a paragraph with a hyperlink is cut into the stretch before it, its content and the stretch after it and the link is kept by restore'() {
        given:
        XWPFDocument source = new XWPFDocument()
        XWPFParagraph paragraph = source.createParagraph()
        appendToParagraph(paragraph, '<w:r><w:t>a</w:t></w:r><w:hyperlink w:anchor="top"><w:r><w:t>b</w:t></w:r></w:hyperlink><w:r><w:t>c</w:t></w:r>')
        XWPFDocument document = open(write(source))

        when:
        WordUnits units = WordUnits.of(hostOf(document))
        List<String> texts = units.units()*.paragraph()*.text
        units.units()[1].paragraph().runs[0].setText('changed', 0)
        units.restore(new MarkdownTemplateLinks())

        then:
        verifyAll {
            units.units()*.role() == [WordUnits.Role.STRETCH, WordUnits.Role.HYPERLINK_CONTENT, WordUnits.Role.STRETCH]
            texts == ['a', 'b', 'c']
            hostOf(document).CTP.sizeOfHyperlinkArray() == 1
            hostOf(document).CTP.getHyperlinkArray(0).anchor == 'top'
            hostOf(document).CTP.getHyperlinkArray(0).getRArray(0).getTArray(0).stringValue == 'changed'
            hostOf(document).CTP.sizeOfRArray() == 2
        }

        cleanup:
        source.close()
        document.close()
    }

    def 'a hyperlink inside a control is cut and a control inside a hyperlink is left whole'() {
        given:
        XWPFDocument source = new XWPFDocument()
        XWPFParagraph paragraph = source.createParagraph()
        appendToParagraph(paragraph, '<w:sdt><w:sdtContent><w:hyperlink w:anchor="a"><w:r><w:t>1</w:t></w:r></w:hyperlink></w:sdtContent></w:sdt><w:hyperlink w:anchor="b"><w:sdt><w:sdtContent><w:r><w:t>2</w:t></w:r></w:sdtContent></w:sdt></w:hyperlink><w:hyperlink w:anchor="c"/>')
        XWPFDocument document = open(write(source))

        when:
        WordUnits units = WordUnits.of(hostOf(document))

        then:
        verifyAll {
            units.units()*.paragraph()*.text == ['1']
            units.units()*.role() == [WordUnits.Role.HYPERLINK_CONTENT]
        }

        cleanup:
        source.close()
        document.close()
    }

    def 'a field, a tracked change, a smart tag and any other child that is no run, mark or container are left out of the units and keep their place and text'() {
        given:
        XWPFDocument source = new XWPFDocument()
        XWPFParagraph paragraph = source.createParagraph()
        appendToParagraph(paragraph, "<w:r><w:t>a</w:t></w:r>${wrapper}<w:r><w:t>b</w:t></w:r>")
        XWPFDocument document = open(write(source))
        String before = hostOf(document).CTP.xmlText()

        when:
        WordUnits units = WordUnits.of(hostOf(document))
        List<String> unitTexts = units.units()*.paragraph()*.text
        units.units()*.paragraph()*.runs*.each { it.setText('x', 0) }
        units.restore(new MarkdownTemplateLinks())

        then:
        verifyAll {
            units.units()*.role() == [WordUnits.Role.STRETCH, WordUnits.Role.STRETCH]
            unitTexts == ['a', 'b']
            hostOf(document).CTP.xmlText() == before.replace('<w:t>a</w:t>', '<w:t>x</w:t>').replace('<w:t>b</w:t>', '<w:t>x</w:t>')
            hostOf(document).CTP.xmlText().contains(inner)
        }

        cleanup:
        source.close()
        document.close()

        where:
        wrapper                                                                                   || inner
        '<w:fldSimple w:instr="PAGE"><w:r><w:t>1</w:t></w:r></w:fldSimple>'                       || '<w:t>1</w:t>'
        '<w:ins w:id="1" w:author="a"><w:r><w:t>2</w:t></w:r></w:ins>'                            || '<w:t>2</w:t>'
        '<w:smartTag w:uri="u" w:element="e"><w:r><w:t>3</w:t></w:r></w:smartTag>'                || '<w:t>3</w:t>'
        '<w:customXml w:element="e"><w:r><w:t>4</w:t></w:r></w:customXml>'                         || '<w:t>4</w:t>'
        '<w:bdo w:val="rtl"><w:r><w:t>5</w:t></w:r></w:bdo>'                                       || '<w:t>5</w:t>'
        '<w:dir w:val="rtl"><w:r><w:t>6</w:t></w:r></w:dir>'                                       || '<w:t>6</w:t>'
        '<mc:AlternateContent xmlns:mc="urn:example:choice"><mc:Choice/></mc:AlternateContent>'    || 'AlternateContent'
        '<w:commentRangeStart w:id="1"/>'                                                          || 'commentRangeStart'
    }

    def 'inline content controls nested far deeper than a call stack allows are cut into one stretch and restored'() {
        given:
        XWPFDocument document = new XWPFDocument()
        XWPFParagraph host = NestedControls.inline(document, NestedControls.DEPTH, 'deep')
        int before = host.CTP.xmlText().length()

        when:
        WordUnits units = WordUnits.of(host)
        List<String> texts = units.units()*.paragraph()*.text
        units.restore(new MarkdownTemplateLinks())

        then:
        verifyAll {
            units.units()*.role() == [WordUnits.Role.CONTROL_CONTENT]
            texts == ['deep']
            host.CTP.xmlText().length() == before
        }

        cleanup:
        document.close()
    }
}
