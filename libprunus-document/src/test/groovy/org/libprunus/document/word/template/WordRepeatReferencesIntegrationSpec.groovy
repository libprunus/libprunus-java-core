package org.libprunus.document.word.template

import static org.libprunus.document.word.fixture.OpenedDocuments.WORD_NAMESPACE
import static org.libprunus.document.word.fixture.OpenedDocuments.appendToParagraph
import static org.libprunus.document.word.fixture.OpenedDocuments.open
import static org.libprunus.document.word.fixture.OpenedDocuments.write

import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import org.apache.poi.common.usermodel.PictureType
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordPlacementRefusal
import org.libprunus.document.word.structure.WordLocation
import org.libprunus.document.word.structure.WordStory
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.template.fixture.FillRun
import spock.lang.Specification

class WordRepeatReferencesIntegrationSpec extends Specification {
    private static byte[] template(boolean complete) {
        byte[] base = WordTemplateBuilder.template().paragraph('{{#rows}}').paragraph('{{label}}').paragraph('{{/rows}}').build()
        open(base).withCloseable { document ->
            def prototype = document.paragraphs[1]
            appendToParagraph(prototype, '<w:bookmarkStart w:id="1" w:name="chapter"/>')
            appendToParagraph(prototype, '<w:hyperlink w:anchor="chapter"><w:r><w:t>jump</w:t></w:r></w:hyperlink>')
            appendToParagraph(document.paragraphs[complete ? 1 : 2], '<w:bookmarkEnd w:id="1"/>')
            write(document)
        }
    }

    private static final String FIELD = '<w:fldSimple w:instr="REF chapter"><w:r><w:t>Ref</w:t></w:r></w:fldSimple>'

    private static byte[] surrounded(boolean complete, String additional = '') {
        byte[] base = WordTemplateBuilder.template()
                .paragraph('Before').paragraph('{{#rows}}').paragraph('{{label}}').paragraph('{{/rows}}').paragraph('After').build()
        open(base).withCloseable { document ->
            def prototype = document.paragraphs[2]
            appendToParagraph(prototype, '<w:bookmarkStart w:id="1" w:name="chapter"/>')
            appendToParagraph(prototype, '<w:hyperlink w:anchor="chapter"><w:r><w:t>jump</w:t></w:r></w:hyperlink>')
            appendToParagraph(document.paragraphs[complete ? 2 : 3], '<w:bookmarkEnd w:id="1"/>')
            if (!additional.isEmpty()) appendToParagraph(prototype, additional)
            write(document)
        }
    }

    private static TemplateValues hiddenRows(int count) {
        TemplateValues.builder().part('rows', (1..count).collect { TemplateValues.hiddenRow() }).build()
    }

    private static int countOf(byte[] docx, String localName) {
        OutputPackage.parse(OutputPackage.entryBytes(docx, 'word/document.xml')).getElementsByTagNameNS('*', localName).length
    }

    private static TemplateValues values(List<String> labels = ['A', 'B']) {
        TemplateValues.builder().part('rows', labels.collect { TemplateValues.builder().text('label', it).build() }).build()
    }

    def 'each repeat retains its own paired bookmark and its own internal link target'() {
        when:
        def result = FillRun.of(template(true), values())

        then:
        def xml = OutputPackage.parse(OutputPackage.entryBytes(result.bytes, 'word/document.xml'))
        def starts = xml.getElementsByTagNameNS(WORD_NAMESPACE, 'bookmarkStart')
        def ends = xml.getElementsByTagNameNS(WORD_NAMESPACE, 'bookmarkEnd')
        def names = (0..<starts.length).collect { starts.item(it).getAttributeNS(WORD_NAMESPACE, 'name') }
        def ids = (0..<starts.length).collect { starts.item(it).getAttributeNS(WORD_NAMESPACE, 'id') }
        verifyAll {
            result.result instanceof WordFill.Filled
            result.readback().bodyTexts() == ['Ajump', 'Bjump']
            starts.length == 2
            ends.length == starts.length
            names.first() == 'chapter'
            names.toSet().size() == starts.length
            ids.toSet().size() == starts.length
            (0..<ends.length).collect { ends.item(it).getAttributeNS(WORD_NAMESPACE, 'id') } == ids
            OutputPackage.hyperlinks(result.bytes)*.anchor == names
        }
    }

    def 'two copied pictures have distinct drawing identities and retain the original image relationship'() {
        given:
        def pixels = new ByteArrayOutputStream()
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), 'png', pixels)
        byte[] base = open(template(true)).withCloseable { document ->
            document.paragraphs[1].createRun().addPicture(new ByteArrayInputStream(pixels.toByteArray()), PictureType.PNG, 'picture.png', 1000, 1000)
            write(document)
        }

        when:
        def result = FillRun.of(base, values())

        then:
        def xml = OutputPackage.parse(OutputPackage.entryBytes(result.bytes, 'word/document.xml'))
        def drawingIds = { String name ->
            def elements = xml.getElementsByTagNameNS('*', name)
            (0..<elements.length).collect { elements.item(it).getAttribute('id') }
        }
        def images = OutputPackage.relationships(result.bytes).findAll { it.type.endsWith('/image') }
        verifyAll {
            result.result instanceof WordFill.Filled
            drawingIds('docPr').size() == 2
            drawingIds('docPr').toSet().size() == 2
            drawingIds('cNvPr').size() == 2
            drawingIds('cNvPr').toSet().size() == 2
            images.size() == 1
            images == OutputPackage.relationships(base).findAll { it.type.endsWith('/image') }
        }
    }

    def 'a bookmark that crosses the repeat boundary refuses the opening location before writing'() {
        when:
        def result = FillRun.of(template(false), values())

        then:
        verifyAll {
            result.result == new WordFill.Misplaced(WordPlacementRefusal.UNSAFE_REFERENCE_TOPOLOGY, new WordLocation(WordStory.BODY, 1, 1))
            result.bytes.length == 0
        }
    }

    def 'a repeated prototype refuses ambiguous bookmark identities without emitting a partial document'() {
        given:
        def input = open(template(true)).withCloseable { document ->
            appendToParagraph(document.paragraphs[1], additional)
            write(document)
        }

        when:
        def result = FillRun.of(input, values())

        then:
        verifyAll {
            result.result == new WordFill.Misplaced(WordPlacementRefusal.UNSAFE_REFERENCE_TOPOLOGY, new WordLocation(WordStory.BODY, 1, 1))
            result.bytes.length == 0
        }

        where:
        additional << [
            '<w:bookmarkStart w:id="2" w:name="CHAPTER"/><w:bookmarkEnd w:id="2"/>',
            '<w:bookmarkStart w:id="1" w:name="second"/>',
            '<w:bookmarkStart w:id="2"/>',
            '<w:bookmarkStart w:id="2" w:name=""/><w:bookmarkEnd w:id="2"/>',
            '<w:bookmarkEnd w:id="1"/>',
            '<w:bookmarkEnd/>'
        ]
    }

    def 'a bookmark beside a field is preserved in one row and refuses copying where it would need remapping'() {
        given:
        def source = open(template(true)).withCloseable { document ->
            appendToParagraph(document.paragraphs[1], '<w:fldSimple w:instr="REF chapter"><w:r><w:t>Ref</w:t></w:r></w:fldSimple>')
            write(document)
        }

        when:
        def result = FillRun.of(source, values(labels))

        then:
        verifyAll {
            if (single) {
                assert result.result instanceof WordFill.Filled
                assert OutputPackage.hyperlinks(result.bytes)*.anchor == ['chapter']
                def document = OutputPackage.parse(OutputPackage.entryBytes(result.bytes, 'word/document.xml'))
                def fields = document.getElementsByTagNameNS(WORD_NAMESPACE, 'fldSimple')
                assert fields.length == 1
                assert fields.item(0).getAttributeNS(WORD_NAMESPACE, 'instr') == 'REF chapter'
            } else {
                assert result.result == new WordFill.Misplaced(WordPlacementRefusal.UNSAFE_REFERENCE_TOPOLOGY, new WordLocation(WordStory.BODY, 1, 1))
                assert result.bytes.length == 0
            }
        }

        where:
        labels     || single
        ['A']      || true
        ['A', 'B'] || false
    }

    def 'a repeat of no items is removed with its own bookmark and link and the paragraphs around it stay'() {
        when:
        def result = FillRun.of(surrounded(true), TemplateValues.builder().part('rows', []).build())

        then:
        verifyAll {
            result.result instanceof WordFill.Filled
            result.readback().bodyTexts() == ['Before', 'After']
            countOf(result.bytes, 'bookmarkStart') == 0
            countOf(result.bytes, 'bookmarkEnd') == 0
            OutputPackage.hyperlinks(result.bytes).isEmpty()
        }
    }

    def 'a repeat whose items are all hidden is replaced by one placeholder each and drops its own bookmark and link'() {
        when:
        def result = FillRun.of(surrounded(true), hiddenRows(2))

        then:
        def texts = result.readback().bodyTexts()
        verifyAll {
            result.result instanceof WordFill.Filled
            texts.size() == 4
            texts.first() == 'Before'
            texts.last() == 'After'
            texts.every { !it.contains('jump') }
            countOf(result.bytes, 'bookmarkStart') == 0
            countOf(result.bytes, 'bookmarkEnd') == 0
        }
    }

    def 'a repeat of no items is removed with its own drawing'() {
        given:
        def pixels = new ByteArrayOutputStream()
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), 'png', pixels)
        byte[] base = open(surrounded(true)).withCloseable { document ->
            document.paragraphs[2].createRun().addPicture(new ByteArrayInputStream(pixels.toByteArray()), PictureType.PNG, 'picture.png', 1000, 1000)
            write(document)
        }

        when:
        def result = FillRun.of(base, TemplateValues.builder().part('rows', []).build())

        then:
        verifyAll {
            result.result instanceof WordFill.Filled
            result.readback().bodyTexts() == ['Before', 'After']
            countOf(result.bytes, 'docPr') == 0
            countOf(result.bytes, 'cNvPr') == 0
            countOf(base, 'docPr') == 1
        }
    }

    def 'a repeat of no items with a field beside its bookmark is refused before writing'() {
        when:
        def result = FillRun.of(surrounded(true, FIELD), TemplateValues.builder().part('rows', []).build())

        then:
        verifyAll {
            result.result == new WordFill.Misplaced(WordPlacementRefusal.UNSAFE_REFERENCE_TOPOLOGY, Locations.body(2))
            result.bytes.length == 0
        }
    }

    def 'a bookmark that crosses the repeat boundary is refused for no copy, one copy and several copies alike'() {
        when:
        def result = FillRun.of(surrounded(false), values(labels))

        then:
        verifyAll {
            result.result == new WordFill.Misplaced(WordPlacementRefusal.UNSAFE_REFERENCE_TOPOLOGY, Locations.body(2))
            result.bytes.length == 0
        }

        where:
        labels << [[], ['A'], ['A', 'B']]
    }

    def 'a single copy keeps the original bookmark identity and link target'() {
        when:
        def result = FillRun.of(surrounded(true), values(['A']))

        then:
        def xml = OutputPackage.parse(OutputPackage.entryBytes(result.bytes, 'word/document.xml'))
        def starts = xml.getElementsByTagNameNS(WORD_NAMESPACE, 'bookmarkStart')
        verifyAll {
            result.result instanceof WordFill.Filled
            result.readback().bodyTexts() == ['Before', 'Ajump', 'After']
            starts.length == 1
            starts.item(0).getAttributeNS(WORD_NAMESPACE, 'id') == '1'
            starts.item(0).getAttributeNS(WORD_NAMESPACE, 'name') == 'chapter'
            OutputPackage.hyperlinks(result.bytes)*.anchor == ['chapter']
        }
    }

    def 'hiding every copy of a cell slice drops the slice bookmark and link and keeps the bookmark outside the slice'() {
        given:
        byte[] base = WordTemplateBuilder.template().table([['', '{{#rows}}', '{{label}}', '{{/rows}}', '']]).build()
        byte[] input = open(base).withCloseable { document ->
            def cells = document.tables[0].getRow(0).tableCells
            appendToParagraph(cells[0].paragraphs[0], '<w:bookmarkStart w:id="7" w:name="outside"/><w:bookmarkEnd w:id="7"/>')
            appendToParagraph(cells[2].paragraphs[0], '<w:bookmarkStart w:id="1" w:name="chapter"/><w:hyperlink w:anchor="chapter"><w:r><w:t>jump</w:t></w:r></w:hyperlink><w:bookmarkEnd w:id="1"/>')
            write(document)
        }

        when:
        def result = FillRun.of(input, hiddenRows(2))

        then:
        assert result.result instanceof WordFill.Filled
        def xml = OutputPackage.parse(OutputPackage.entryBytes(result.bytes, 'word/document.xml'))
        def starts = xml.getElementsByTagNameNS(WORD_NAMESPACE, 'bookmarkStart')
        def cells = result.readback().tableTexts()[0][0]
        verifyAll {
            result.result instanceof WordFill.Filled
            cells.size() == 8
            cells.first() == WordReadback.of(input).tableTexts()[0][0].first()
            cells.last() == WordReadback.of(input).tableTexts()[0][0].last()
            cells.findAll { !it.isEmpty() }.size() == 2
            cells.every { !it.contains('jump') }
            starts.length == 1
            starts.item(0).getAttributeNS(WORD_NAMESPACE, 'name') == 'outside'
            starts.item(0).getAttributeNS(WORD_NAMESPACE, 'id') == '7'
            countOf(result.bytes, 'bookmarkEnd') == 1
            OutputPackage.hyperlinks(result.bytes).isEmpty()
        }
    }
}
