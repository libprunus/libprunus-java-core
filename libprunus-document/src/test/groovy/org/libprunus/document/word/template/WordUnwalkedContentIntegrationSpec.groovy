package org.libprunus.document.word.template

import static org.libprunus.document.word.structure.fixture.Locations.body

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.fixture.PlacedFieldBuilder
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.inspection.WordPlacementRefusal
import org.libprunus.document.word.structure.WordStory
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.UnwalkedTemplates
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFtnEdn
import spock.lang.Specification

class WordUnwalkedContentIntegrationSpec extends Specification {

    def 'a marker in a block element the walk leaves out is misplaced at the position that element takes as a paragraph'() {
        given:
        byte[] template = UnwalkedTemplates.blockChild(['{{a}}', 'b'], UnwalkedTemplates.customXml('{{x}}'), ['c'])

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.body(3))
    }

    def 'a marker in a block element the walk leaves out is refused by the fill naming that position and nothing is written'() {
        given:
        byte[] template = UnwalkedTemplates.blockChild(['{{a}}', 'b'], UnwalkedTemplates.customXml('{{x}}'), ['c'])

        when:
        FillRun run = FillRun.of(template, [a: 'A'])

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.body(3))
            run.bytes.length == 0
        }
    }

    def 'a part that spans a block element holding a marker is misplaced at that element and one holding none copies it raw once per item'() {
        given:
        byte[] template = UnwalkedTemplates.blockChild(['{{#x}}'], UnwalkedTemplates.customXml(text), ['{{/x}}'])

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == expected

        where:
        text    || expected
        '{{n}}' || new WordInspection.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.body(2))
        'plain' || new WordInspection.Declared([new PlacedFieldBuilder().name('x').places([body(1)]).build()])
    }

    def 'a block element between part markers that holds no marker is copied once per item and the original is removed'() {
        given:
        byte[] template = UnwalkedTemplates.blockChild(['{{#x}}'], UnwalkedTemplates.customXml('plain'), ['{{/x}}'])
        TemplateValues item = TemplateValues.builder().build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().part('x', [item, item, item]).build())

        then:
        run.result instanceof WordFill.Filled
        def document = OpenedDocuments.open(run.bytes)
        String body = document.document.body.xmlText()
        verifyAll {
            body.count('<w:customXml') == 3
            !body.contains('{{#x}}')
            !body.contains('{{/x}}')
        }

        cleanup:
        document?.close()
    }

    def 'a marker in a note is refused by the fill at that note and nothing is written'() {
        given:
        byte[] template = UnwalkedTemplates.notes(['{{a}}'], footnotes, endnotes, comments, true)

        when:
        FillRun run = FillRun.of(template, [a: 'A'])

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, expectedLocation)
            run.bytes.length == 0
        }

        where:
        footnotes   | endnotes    | comments    || expectedLocation
        [['{{n}}']] | []          | []          || Locations.at(WordStory.FOOTNOTE, 1, 1)
        [['plain']] | [['{{n}}']] | []          || Locations.at(WordStory.ENDNOTE, 1, 1)
        [['plain']] | [['plain']] | [['{{n}}']] || Locations.at(WordStory.COMMENT, 1, 1)
    }

    def 'a note holding no marker or an escaped one is left as it is while the body is filled'() {
        given:
        byte[] template = UnwalkedTemplates.notes(['{{a}}'], [['plain', '\\{{n}}']], [['plain']], [['plain']], true)

        when:
        FillRun run = FillRun.of(template, [a: 'A'])

        then:
        run.result instanceof WordFill.Filled
        def document = OpenedDocuments.open(run.bytes)
        verifyAll {
            document.paragraphs*.text == ['A']
            document.footnotes*.paragraphs*.text.flatten().containsAll(['plain', '\\{{n}}'])
        }

        cleanup:
        document?.close()
    }

    def 'a note that declares itself normal is counted as a note like one that declares nothing'() {
        given:
        XWPFDocument source = new XWPFDocument()
        source.createParagraph().createRun().setText('{{a}}')
        source.createFootnote().createParagraph().createRun().setText('plain')
        def typed = source.createFootnote()
        typed.getCTFtnEdn().setType(STFtnEdn.NORMAL)
        typed.createParagraph().createRun().setText('{{n}}')
        byte[] template = OpenedDocuments.write(source)
        source.close()

        when:
        FillRun run = FillRun.of(template, [a: 'A'])

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.at(WordStory.FOOTNOTE, 2, 1))
            run.bytes.length == 0
        }
    }
}
