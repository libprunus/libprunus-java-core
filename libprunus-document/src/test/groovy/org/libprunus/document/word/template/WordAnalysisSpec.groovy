package org.libprunus.document.word.template

import static OpenedDocuments.open
import static org.libprunus.document.template.fixture.RefusedMarkers.inOpenPart
import static org.libprunus.document.template.fixture.RefusedMarkers.named
import static org.libprunus.document.template.fixture.RefusedMarkers.unnamed

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.fixture.PlacedFieldBuilder
import org.libprunus.document.template.syntax.TemplateDeclaration
import org.libprunus.document.template.syntax.TemplateField
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordPlacementRefusal
import org.libprunus.document.word.structure.WordLocation
import org.libprunus.document.word.structure.WordStory
import org.libprunus.document.word.structure.content.WordParagraphs
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.template.fixture.UnwalkedTemplates
import spock.lang.Specification

class WordAnalysisSpec extends Specification {

    private static WordLocation body(int paragraph) {
        new WordLocation(WordStory.BODY, 1, paragraph)
    }

    private static WordAnalysis.Outcome analyze(WordTemplateBuilder builder) {
        XWPFDocument document = open(builder.build())
        try {
            WordAnalysis.of(document)
        } finally {
            document.close()
        }
    }

    def 'placed fields keep the order of the declared fields and place each marker at the paragraph of its host'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template()
                .paragraph('{{a}} {{b}}')
                .paragraph('{{#x}}')
                .paragraph('{{c}} {{a}}')
                .paragraph('{{/x}}')
                .header('{{d}}')
                .footer('{{b}}'))

        then:
        verifyAll {
            outcome instanceof WordAnalysis.Analyzed
            outcome.placedFields() == [
                new PlacedField.Text('a', [body(1)]),
                new PlacedField.Text('b', [body(1), Locations.at(WordStory.FOOTER_DEFAULT, 1, 1)]),
                new PlacedFieldBuilder().name('x').places([body(2)]).fields([new PlacedField.Text('c', [body(3)]), new PlacedField.Text('a', [body(3)])]).build(),
                new PlacedField.Text('d', [Locations.at(WordStory.HEADER_DEFAULT, 1, 1)])
            ]
        }
    }

    def 'the markers of one paragraph holding inline content controls all take the ordinal of that paragraph'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('first').inlineContentControl('Dear {{a}} ', '{{b}}', '!{{c}}').paragraph('{{d}}'))

        then:
        verifyAll {
            outcome instanceof WordAnalysis.Analyzed
            outcome.placedFields() == [
                new PlacedField.Text('a', [body(2)]),
                new PlacedField.Text('b', [body(2)]),
                new PlacedField.Text('c', [body(2)]),
                new PlacedField.Text('d', [body(3)])
            ]
        }
    }

    def 'a marker split across runs is placed once and an escaped marker is not placed'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('{{na', 'me}}').paragraph('Write \\{{name}} for {{name}}'))

        then:
        verifyAll {
            outcome instanceof WordAnalysis.Analyzed
            outcome.placedFields() == [new PlacedField.Text('name', [body(1), body(2)])]
        }
    }

    def 'a part still open at the end of the body is refused at its opening paragraph even when headers follow'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('a').paragraph('{{#x}}').header('plain'))

        then:
        outcome == new WordAnalysis.Refused(new TemplateDeclaration.Refusal(TemplateRefusal.UNCLOSED_PART, named('x')), body(2))
    }

    def 'a field in a header is declared after the fields of the body'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('{{a}}').header('{{b}}').footer('{{c}}'))

        then:
        verifyAll {
            outcome instanceof WordAnalysis.Analyzed
            outcome.fields() == [new TemplateField.Text('a'), new TemplateField.Text('b'), new TemplateField.Text('c')]
        }
    }

    def 'markers in different containers are misplaced as spanning containers at the paragraph of the start marker'() {
        when:
        WordAnalysis.Outcome outcome = analyze(builder)

        then:
        outcome == new WordAnalysis.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, body(ordinal))

        where:
        builder                                                                                     || ordinal
        WordTemplateBuilder.template().paragraph('{{#x}}').table([['{{/x}}']])                    || 1
        WordTemplateBuilder.template().paragraph('a').table([['{{#x}}']]).table([['{{/x}}']])      || 2
    }

    def 'a single row with anything but blank text outside its markers is misplaced at the start marker'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('a').table([cells]))

        then:
        outcome == expected

        where:
        cells                                         || expected
        ['{{title}}', '{{#lines}}', '{{/lines}}']      || new WordAnalysis.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, body(3))
        ['{{#lines}}', '{{/lines}}', 'tail']           || new WordAnalysis.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, body(2))
    }

    def 'a single row with blank text outside its markers and anything between them is analyzed as a part'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().table([[' ', '{{#lines}}', '{{name}}', '{{/lines}}', '']]))

        then:
        verifyAll {
            outcome instanceof WordAnalysis.Analyzed
            outcome.fields() == [new TemplateField.Part('lines', [new TemplateField.Text('name')])]
        }
    }

    def 'a part marker padded with blanks is alone in its paragraph'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('  {{#x}} ').paragraph('{{a}}').paragraph(' {{/x}}  '))

        then:
        verifyAll {
            outcome instanceof WordAnalysis.Analyzed
            outcome.parts()*.name() == ['x']
        }
    }

    def 'a table between two markers in one body is part of the part'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('{{#x}}').table([['{{a}}']]).paragraph('{{/x}}'))

        then:
        verifyAll {
            outcome instanceof WordAnalysis.Analyzed
            outcome.fields() == [new TemplateField.Part('x', [new TemplateField.Text('a')])]
        }
    }

    def 'a fault in the markers before a lexical fault in the same paragraph is reported first'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('a').paragraph(text))

        then:
        outcome == new WordAnalysis.Refused(new TemplateDeclaration.Refusal(reason, marker), body(2))

        where:
        text                    || reason                           | marker
        '{{x}} {{#x}} {{bad'    || TemplateRefusal.CONFLICTING_FIELD | named('x')
        '{{x}} {{bad'           || TemplateRefusal.UNCLOSED_MARKER   | unnamed()
        '{{#a}} {{#b}} {{ }}'   || TemplateRefusal.NESTED_PART       | inOpenPart('b', 'a')
    }

    def 'a paragraph that holds a part marker and other markers or text is misplaced'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('a').paragraph(text))

        then:
        outcome == new WordAnalysis.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, body(2))

        where:
        text << ['{{#x}}{{b}}', '{{#x}}{{/x}}', 'tail {{#x}}', '{{#x}} tail']
    }

    def 'a marker row that holds more than the marker is misplaced at the paragraph of its marker'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().table(rows))

        then:
        outcome == new WordAnalysis.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, body(ordinal))

        where:
        rows                                                         || ordinal
        [['{{#x}}', 'extra'], ['p', ''], ['{{/x}}', '']]             || 1
        [['{{#x}}', ''], ['p', ''], ['{{/x}}', 'extra']]             || 5
    }

    def 'a part marker in a content control is misplaced and a text placeholder there is declared'() {
        given:
        XWPFDocument source = open(WordTemplateBuilder.template().paragraph('body').contentControl(text).build())

        when:
        WordAnalysis.Outcome outcome = WordAnalysis.of(source)

        then:
        verifyAll {
            expected == null ? outcome instanceof WordAnalysis.Analyzed : outcome == new WordAnalysis.Misplaced(expected, body(2))
            expected != null || outcome.fields() == [new TemplateField.Text('a')]
        }

        cleanup:
        source.close()

        where:
        text      || expected
        '{{a}}'   || null
        '{{#a}}'  || WordPlacementRefusal.PART_SPANS_CONTAINERS
    }


    def 'an end marker in a content control is misplaced at the start marker when a part is open and refused when none is'() {
        when:
        WordAnalysis.Outcome outcome = analyze(builder)

        then:
        outcome == expected

        where:
        builder                                                                                  || expected
        WordTemplateBuilder.template().paragraph('a').paragraph('{{#x}}').contentControl('{{/x}}') || new WordAnalysis.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, body(2))
        WordTemplateBuilder.template().paragraph('a').contentControl('{{/x}}')                     || new WordAnalysis.Refused(new TemplateDeclaration.Refusal(TemplateRefusal.UNEXPECTED_PART_END, named('x')), body(2))
    }

    def 'a part marker in a header or footer is misplaced at its location'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('body').header(headerText).footer(footerText))

        then:
        outcome == new WordAnalysis.Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, location)

        where:
        headerText | footerText || location
        '{{#x}}'   | 'plain'    || new WordLocation(WordStory.HEADER_DEFAULT, 1, 1)
        'plain'    | '{{#x}}'   || new WordLocation(WordStory.FOOTER_DEFAULT, 1, 1)
        'plain'    | '{{/x}}'   || new WordLocation(WordStory.FOOTER_DEFAULT, 1, 1)
    }

    def 'every analyzed paragraph is found by its identity with the slots that filling needs'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('plain').paragraph('Dear {{a}}, \\{{b}}').paragraph('{{d}}').build())

        when:
        WordAnalysis.Analyzed analyzed = WordAnalysis.of(document) as WordAnalysis.Analyzed
        Map byParagraph = analyzed.hostedByXml()

        then:
        verifyAll {
            byParagraph.size() == 3
            analyzed.hosted().every { byParagraph.get(it.host().CTP).is(it) }
            analyzed.hosted()*.placed()*.size() == [1, 1, 1]
            analyzed.hosted().collect { it.placed()*.slots()*.size() } == [[0], [2], [1]]
            analyzed.hosted()*.hasSlots() == [false, true, true]
        }

        cleanup:
        document.close()
    }

    def 'a paragraph holding inline content controls is analyzed as one unit for each stretch and each control sharing its ordinal'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('first').inlineContentControl('Dear {{a}} ', '{{b}}', '!{{c}}').paragraph('{{d}}').build())

        when:
        WordAnalysis.Analyzed analyzed = WordAnalysis.of(document) as WordAnalysis.Analyzed

        then:
        verifyAll {
            analyzed.fields() == ['a', 'b', 'c', 'd'].collect { new TemplateField.Text(it) }
            analyzed.hosted()*.placed()*.size() == [1, 3, 1]
            analyzed.hosted()[1].placed()*.site()*.location()*.paragraph() == [2, 2, 2]
            analyzed.hosted()[1].placed()*.site()*.container() == [WordParagraphs.Container.SHARED_WITH_INLINE, WordParagraphs.Container.CONTENT_CONTROL, WordParagraphs.Container.SHARED_WITH_INLINE]
            analyzed.hosted()[2].placed()[0].site().location().paragraph() == 3
        }

        cleanup:
        document.close()
    }

    def 'a marker the text of an inline content control carries is refused like one in a block control'() {
        when:
        WordAnalysis.Outcome outcome = analyze(builder)

        then:
        outcome == expected

        where:
        builder                                                                                                   || expected
        WordTemplateBuilder.template().paragraph('a').inlineContentControl('x', '{{#p}}', 'y')                   || new WordAnalysis.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, body(2))
        WordTemplateBuilder.template().paragraph('{{#p}}').inlineContentControl('x', '{{/p}}', 'y')             || new WordAnalysis.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, body(1))
        WordTemplateBuilder.template().paragraph('a').inlineContentControl('{{#p}}', 'z', 'y')                   || new WordAnalysis.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, body(2))
    }

    def 'an end marker after a closed part is refused as unexpected even inside a content control'() {
        when:
        WordAnalysis.Outcome outcome = analyze(WordTemplateBuilder.template().paragraph('{{#x}}').paragraph('{{/x}}').contentControl('{{/y}}'))

        then:
        outcome == new WordAnalysis.Refused(new TemplateDeclaration.Refusal(TemplateRefusal.UNEXPECTED_PART_END, named('y')), body(3))
    }

    def 'a paragraph inside a block control that holds an inline control keeps the control container for its stretches'() {
        given:
        XWPFDocument source = new XWPFDocument()
        source.createParagraph().createRun().setText('a')
        def paragraph = source.document.body.addNewSdt().addNewSdtContent().addNewP()
        paragraph.addNewR().addNewT().setStringValue('{{x}}')
        paragraph.addNewSdt().addNewSdtContent().addNewR().addNewT().setStringValue('{{y}}')
        XWPFDocument document = open(OpenedDocuments.write(source))

        when:
        WordAnalysis.Analyzed analyzed = WordAnalysis.of(document) as WordAnalysis.Analyzed

        then:
        analyzed.hosted()[1].placed()*.site()*.container() == [WordParagraphs.Container.CONTENT_CONTROL] * 2

        cleanup:
        source.close()
        document.close()
    }

    private static final Map<String, String> UNSUPPORTED = [
        textBox   : '<w:r><w:pict><w:txbxContent><w:p><w:r><w:t>TEXT</w:t></w:r></w:p></w:txbxContent></w:pict></w:r>',
        insertion : '<w:ins w:id="1"><w:r><w:t>TEXT</w:t></w:r></w:ins>',
        deletion  : '<w:del w:id="1"><w:r><w:t>TEXT</w:t></w:r></w:del>',
        smartTag  : '<w:smartTag w:uri="u" w:element="e"><w:r><w:t>TEXT</w:t></w:r></w:smartTag>',
        linkedSdt : '<w:hyperlink><w:sdt><w:sdtContent><w:r><w:t>TEXT</w:t></w:r></w:sdtContent></w:sdt></w:hyperlink>'
    ]

    private static WordAnalysis.Outcome analyzeWithContainer(String container, String text) {
        XWPFDocument source = open(WordTemplateBuilder.template().paragraph('first').paragraph('second').build())
        OpenedDocuments.appendToParagraph(source.paragraphs[1], UNSUPPORTED[container].replace('TEXT', text))
        XWPFDocument document = open(OpenedDocuments.write(source))
        try {
            WordAnalysis.of(document)
        } finally {
            source.close()
            document.close()
        }
    }

    def 'a marker in a container the library does not walk is misplaced at the paragraph that holds the container'() {
        expect:
        analyzeWithContainer(container, '{{a}}') == new WordAnalysis.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, body(2))

        where:
        container << UNSUPPORTED.keySet().toList()
    }

    def 'a container the library does not walk that holds no marker leaves the template analyzed'() {
        when:
        WordAnalysis.Outcome outcome = analyzeWithContainer(container, 'plain')

        then:
        outcome instanceof WordAnalysis.Analyzed

        where:
        container << UNSUPPORTED.keySet().toList()
    }

    private static WordAnalysis.Outcome analyzeMarkerRows(int controlRow, String controlText, String noteText = null) {
        XWPFDocument source = new XWPFDocument()
        def table = source.createTable(3, 2)
        ['{{#x}}', 'p', '{{/x}}'].eachWithIndex { String text, int row -> table.getRow(row).getCell(0).paragraphs[0].createRun().setText(text) }
        if (controlText != null) {
            table.getRow(controlRow).getCell(1).paragraphs[0].CTP.addNewSdt().addNewSdtContent().addNewR().addNewT().setStringValue(controlText)
        }
        if (noteText != null) {
            source.createFootnote().createParagraph().createRun().setText(noteText)
        }
        XWPFDocument document = open(OpenedDocuments.write(source))
        try {
            WordAnalysis.of(document)
        } finally {
            source.close()
            document.close()
        }
    }

    private static WordAnalysis.Outcome analyzeWithRaw(List<String> texts, int rawParagraph, String raw) {
        XWPFDocument source = new XWPFDocument()
        texts.each { source.createParagraph().createRun().setText(it) }
        OpenedDocuments.appendToParagraph(source.paragraphs[rawParagraph], raw)
        XWPFDocument document = open(OpenedDocuments.write(source))
        try {
            WordAnalysis.of(document)
        } finally {
            source.close()
            document.close()
        }
    }

    private static WordAnalysis.Outcome analyze(byte[] template) {
        XWPFDocument document = open(template)
        try {
            WordAnalysis.of(document)
        } finally {
            document.close()
        }
    }

    def 'a marker held by an inline control in a marker row of a row part is misplaced at that paragraph'() {
        expect:
        analyzeMarkerRows(row, '{{a}}') == new WordAnalysis.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, body(ordinal))

        where:
        row || ordinal
        0   || 2
        2   || 6
    }

    def 'an inline control without a marker in a marker row is more than the marker and is misplaced at the paragraph of that marker'() {
        expect:
        analyzeMarkerRows(row, 'plain') == new WordAnalysis.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, body(ordinal))

        where:
        row || ordinal
        0   || 1
        2   || 5
    }

    def 'a marker in a control of a marker row is reported at that control even when a footnote after the footers holds a marker too'() {
        expect:
        analyzeMarkerRows(0, '{{a}}', '{{n}}') == new WordAnalysis.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, body(2))
    }

    def 'rows between marker rows with no inline control are analyzed as a row part'() {
        expect:
        analyzeMarkerRows(0, null) instanceof WordAnalysis.Analyzed
    }

    def 'a part marker in a paragraph that also holds content which is no text is misplaced as not alone and spelling marks and bookmarks do not count'() {
        when:
        WordAnalysis.Outcome outcome = analyzeWithRaw(['{{#x}}', 'p', '{{/x}}'], 0, raw)

        then:
        expectedRefusal == null ? outcome instanceof WordAnalysis.Analyzed : outcome == new WordAnalysis.Misplaced(expectedRefusal, body(1))

        where:
        raw                                                                                                   || expectedRefusal
        '<w:r><w:drawing/></w:r>'                                                                             || WordPlacementRefusal.PART_MARKER_NOT_ALONE
        '<w:r><w:tab/></w:r>'                                                                                 || WordPlacementRefusal.PART_MARKER_NOT_ALONE
        '<w:bookmarkStart w:id="1" w:name="mark"/><w:proofErr w:type="spellStart"/><w:bookmarkEnd w:id="1"/>' || null
    }

    def 'a marker row holding a paragraph that is blank but not plain text is misplaced at the paragraph of its marker'() {
        given:
        XWPFDocument source = new XWPFDocument()
        def table = source.createTable(3, 2)
        ['{{#x}}', 'p', '{{/x}}'].eachWithIndex { String text, int row -> table.getRow(row).getCell(0).paragraphs[0].createRun().setText(text) }
        OpenedDocuments.appendToParagraph(table.getRow(0).getCell(1).paragraphs[0], '<w:r><w:drawing/></w:r>')
        byte[] template = OpenedDocuments.write(source)
        source.close()

        expect:
        analyze(template) == new WordAnalysis.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, body(1))
    }

    def 'a block element the walk leaves out holding a marker is misplaced at the position it takes as a paragraph'() {
        expect:
        analyze(UnwalkedTemplates.blockChild(['a', 'b'], UnwalkedTemplates.customXml('{{x}}'), ['c'])) ==
                new WordAnalysis.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, body(3))
    }

    def 'a marker in a footnote, an endnote or a comment is misplaced at that note or comment, separators not counted'() {
        when:
        WordAnalysis.Outcome outcome = analyze(UnwalkedTemplates.notes(['{{a}}', 'b'], footnotes, endnotes, comments, true))

        then:
        expectedLocation == null ? outcome instanceof WordAnalysis.Analyzed : outcome == new WordAnalysis.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, expectedLocation)

        where:
        footnotes                | endnotes    | comments    || expectedLocation
        [['{{n}}']]              | []          | []          || new WordLocation(WordStory.FOOTNOTE, 1, 1)
        [['plain'], ['x', '{{n}}']] | []       | []          || new WordLocation(WordStory.FOOTNOTE, 2, 2)
        [['plain']]              | [['{{n}}']] | []          || new WordLocation(WordStory.ENDNOTE, 1, 1)
        [['plain']]              | [['plain']] | [['{{n}}']] || new WordLocation(WordStory.COMMENT, 1, 1)
        [['\\{{n}}']]            | [['plain']] | []          || null
    }

    def 'a part still open when the body ends is refused before a marker in a footnote is reached'() {
        expect:
        analyze(UnwalkedTemplates.notes(['{{#x}}'], [['{{n}}']], [], [], false)) == new WordAnalysis.Refused(new TemplateDeclaration.Refusal(TemplateRefusal.UNCLOSED_PART, named('x')), body(1))
    }
}
