package org.libprunus.document.word.structure.content

import org.apache.poi.wp.usermodel.HeaderFooterType
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.structure.WordLocation
import org.libprunus.document.word.structure.WordStory
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHdrFtr
import spock.lang.Specification

class WordSectionsSpec extends Specification {

    private final XWPFDocument source = new XWPFDocument()
    private XWPFDocument reopened

    def cleanup() {
        source.close()
        reopened?.close()
    }

    private XWPFDocument reopen() {
        reopened = OpenedDocuments.open(OpenedDocuments.write(source))
    }

    private CTSectPr sectionBreak() {
        source.createParagraph().CTP.addNewPPr().addNewSectPr()
    }

    def 'headers and footers of each type are placed at the section that references them with the type as the story'() {
        given:
        [HeaderFooterType.DEFAULT, HeaderFooterType.FIRST, HeaderFooterType.EVEN].each { source.createHeader(it); source.createFooter(it) }
        XWPFDocument document = reopen()

        when:
        Map placements = WordSections.of(document)

        then:
        verifyAll {
            document.headerList.collect { placements[it].story() }.toSet() == [WordStory.HEADER_DEFAULT, WordStory.HEADER_FIRST, WordStory.HEADER_EVEN].toSet()
            document.footerList.collect { placements[it].story() }.toSet() == [WordStory.FOOTER_DEFAULT, WordStory.FOOTER_FIRST, WordStory.FOOTER_EVEN].toSet()
            (document.headerList + document.footerList).every { placements[it].storyNumber() == 1 }
        }
    }

    def 'sections are counted in document order with the body section last and a part several sections reference is placed at the first'() {
        given:
        def shared = source.createHeader(HeaderFooterType.DEFAULT)
        def last = source.createHeader(HeaderFooterType.FIRST)
        String sharedId = source.getRelationId(shared)
        sectionBreak().addNewHeaderReference().with { id = sharedId; type = STHdrFtr.DEFAULT }
        source.createParagraph()
        source.createParagraph().setStyle('Plain')
        sectionBreak().addNewHeaderReference().with { id = sharedId; type = STHdrFtr.DEFAULT }
        XWPFDocument document = reopen()

        when:
        Map placements = WordSections.of(document)

        then:
        verifyAll {
            placements.values().toSet() == [new WordSections.Placement(WordStory.HEADER_DEFAULT, 1), new WordSections.Placement(WordStory.HEADER_FIRST, 3)].toSet()
            placements.size() == 2
        }
    }

    def 'a header or footer no section references is the default one of no section'() {
        given:
        source.createParagraph().createRun().setText('body')
        source.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun().setText('head')
        source.createFooter(HeaderFooterType.DEFAULT).createParagraph().createRun().setText('foot')
        source.document.body.sectPr.with { removeHeaderReference(0); removeFooterReference(0) }
        XWPFDocument document = reopen()

        expect:
        verifyAll {
            WordSections.unreferencedHeader() == new WordSections.Placement(WordStory.HEADER_DEFAULT, 0)
            WordSections.unreferencedFooter() == new WordSections.Placement(WordStory.FOOTER_DEFAULT, 0)
            WordParagraphs.hosts(document)*.location() == [
                new WordLocation(WordStory.BODY, 1, 1),
                new WordLocation(WordStory.HEADER_DEFAULT, 0, 1),
                new WordLocation(WordStory.FOOTER_DEFAULT, 0, 1)
            ]
        }
    }

    def 'a reference without a type is a default one and a reference to no part is passed over'() {
        given:
        def header = source.createHeader(HeaderFooterType.DEFAULT)
        header.createParagraph().createRun().setText('plain')
        String id = source.getRelationId(header)
        source.document.body.sectPr.with {
            removeHeaderReference(0)
            addNewHeaderReference().setId('rId999')
            addNewHeaderReference().setId(id)
        }
        XWPFDocument document = reopen()

        when:
        Map placements = WordSections.of(document)

        then:
        placements[document.headerList[0]] == new WordSections.Placement(WordStory.HEADER_DEFAULT, 1)
    }

    def 'a document without headers and footers has nothing to place'() {
        expect:
        WordSections.of(source).isEmpty()
    }
}
