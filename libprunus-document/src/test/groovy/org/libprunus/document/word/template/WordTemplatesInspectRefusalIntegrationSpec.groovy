package org.libprunus.document.word.template

import static org.libprunus.document.word.structure.fixture.Locations.body

import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplateContract.TemplateSyntax
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.fixture.PlacedFieldBuilder
import org.libprunus.document.template.fixture.RefusedMarkers
import org.libprunus.document.word.fixture.PageKind
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.inspection.WordPlacementRefusal
import org.libprunus.document.word.structure.WordStory
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.structure.fixture.NoteKind
import org.libprunus.document.word.structure.fixture.PagePlacement
import org.libprunus.document.word.template.fixture.BlockContainerPlace
import org.libprunus.document.word.template.fixture.GrammarRefusals
import org.libprunus.document.word.template.fixture.InlineHost
import org.libprunus.document.word.template.fixture.MarkerCompanion
import org.libprunus.document.word.template.fixture.MarkerRow
import org.libprunus.document.word.template.fixture.SpanningTemplate
import org.libprunus.document.word.template.fixture.UnsupportedContainer
import org.libprunus.document.word.template.fixture.UnsupportedContainerTemplates
import org.libprunus.document.word.template.fixture.WordRefusalBuilder
import spock.lang.Specification

class WordTemplatesInspectRefusalIntegrationSpec extends Specification {
    private static WordInspection inspect(byte[] template) {
        WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())
    }

    def 'a template that does not parse is refused with the reason, the marker names and the location of the offending paragraph'() {
        given:
        def input = new ByteArrayInputStream(WordTemplateBuilder.documentOf(refusal.paragraphs))
        def syntax = GrammarRefusals.usesScalarLists(reason) ?
                TemplateSyntax.SCALAR_LIST : TemplateSyntax.LITERAL_SUFFIX
        def template = new WordTemplate(input, syntax)

        when:
        WordInspection result = WordTemplates.inspect(template, WordLimitsBuilder.limits())

        then:
        result == new WordRefusalBuilder().reason(reason).marker(RefusedMarkers.BY_REASON[reason]).location(Locations.body(refusal.paragraph)).inspection()

        where:
        reason << GrammarRefusals.BY_REASON.keySet()
        refusal = GrammarRefusals.BY_REASON[reason]
    }

    def 'an unclosed part is refused at the start marker of the last part opened and not at an earlier closed part'() {
        when:
        WordInspection result = inspect(WordTemplateBuilder.documentOf(['{{#first}}', '{{/first}}', '{{#second}}']))

        then:
        result == new WordRefusalBuilder()
                .reason(TemplateRefusal.UNCLOSED_PART)
                .marker(RefusedMarkers.named('second'))
                .location(Locations.body(3))
                .inspection()
    }

    def 'a fault in the markers before a later malformed marker in the same paragraph is the one refused'() {
        when:
        WordInspection result = inspect(WordTemplateBuilder.documentOf(['a', '{{/batch}} {{b']))

        then:
        result == new WordRefusalBuilder()
                .reason(TemplateRefusal.UNEXPECTED_PART_END)
                .marker(RefusedMarkers.BY_REASON[TemplateRefusal.UNEXPECTED_PART_END])
                .location(Locations.body(2))
                .inspection()
    }

    def 'the refusals pinned for a Word template are every refusal there is'() {
        given:
        Set<TemplateRefusal> pinned = GrammarRefusals.BY_REASON.keySet()
        Set<TemplateRefusal> expected = TemplateRefusal.values().toList().toSet()

        expect:
        verifyAll {
            !expected.isEmpty()
            pinned.size() == expected.size()
            pinned == expected
        }
    }

    def 'a refused marker names its fields trimmed of the spaces inside its braces'() {
        when:
        WordInspection result = inspect(WordTemplateBuilder.documentOf(refusal.paragraphs))

        then:
        result == new WordRefusalBuilder().reason(reason).marker(RefusedMarkers.BY_REASON[reason]).location(Locations.body(refusal.paragraph)).inspection()

        where:
        reason << GrammarRefusals.PADDED.keySet()
        refusal = GrammarRefusals.PADDED[reason]
    }

    def 'a grammar refusal in a footer is refused at the footer paragraph'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('body').footer('tail {{name').build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.at(WordStory.FOOTER_DEFAULT, 1, 1)).inspection()
    }

    def 'markers that parse but sit where Word cannot hold them are misplaced at the offending paragraph'() {
        when:
        WordInspection result = inspect(WordTemplateBuilder.documentOf(paragraphs))

        then:
        result == new WordInspection.Misplaced(reason, Locations.body(paragraph))

        where:
        paragraphs                                              || reason                                   | paragraph
        ['intro', 'Group {{#group}}', '{{name}}', '{{/group}}'] || WordPlacementRefusal.PART_MARKER_NOT_ALONE | 2
        ['intro', '{{#group}}', '{{name}}', '{{/group}} tail']  || WordPlacementRefusal.PART_MARKER_NOT_ALONE | 4
    }

    def 'the paragraph number of a misplacement counts the paragraphs of table cells in document order'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('a')
                .table([['b', 'c']])
                .paragraph('d {{#x}}')
                .paragraph('{{/x}}')
                .build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, Locations.body(4))
    }

    def 'a repeated part in a header or a footer is misplaced at the story of its kind in the section using it'() {
        given:
        WordTemplateBuilder builder = WordTemplateBuilder.template().table([['x', 'y']]).paragraph('body {{name}}')
        placement.add(builder, 1, kind, '{{#group}}')

        when:
        WordInspection result = inspect(builder.build())

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, Locations.at(story, 1, 1))

        where:
        [placement, kind] << [PagePlacement.values().toList(), PageKind.values().toList()].combinations()
        story = placement.story(kind)
    }

    def 'a repeated part in a header or a footer of a later section is located by that section'() {
        given:
        WordTemplateBuilder builder = WordTemplateBuilder.template().paragraph('one').sectionBreak().paragraph('two {{name}}')
        placement.add(builder, section, kind, '{{#group}}')

        when:
        WordInspection result = inspect(builder.build())

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, Locations.at(story, section, 1))

        where:
        [placement, kind, section] << [PagePlacement.values().toList(), PageKind.values().toList(), [1, 2]].combinations()
        story = placement.story(kind)
    }

    def 'a header used by several sections is located at the first of them'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('one')
                .sectionBreak()
                .paragraph('two {{name}}')
                .header(1, PageKind.DEFAULT, '{{#group}}')
                .sharedDefaultHeader(1, 2)
                .build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, Locations.at(WordStory.HEADER_DEFAULT, 1, 1))
    }

    def 'a header that no section uses is located as a default header with section number zero'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('body {{name}}').unreferencedHeader('{{#group}}').build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, Locations.at(WordStory.HEADER_DEFAULT, 0, 1))
    }

    def 'a grammar refusal in a later section header is located by that section'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('one')
                .sectionBreak()
                .paragraph('two')
                .header(2, PageKind.FIRST, 'tail {{name')
                .build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.at(WordStory.HEADER_FIRST, 2, 1)).inspection()
    }

    def 'a part marker row that holds more than the marker is misplaced at the paragraph holding that marker'() {
        given:
        byte[] template = WordTemplateBuilder.template().table(rows).build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, Locations.body(paragraph))

        where:
        rows                                                            || paragraph
        [['{{#group}}', 'extra'], ['{{name}}', ''], ['{{/group}}', '']] || 1
        [['{{#group}}', ''], ['{{name}}', ''], ['{{/group}}', 'extra']] || 5
    }

    def 'part markers in one cell, in different cells of one row and in different rows are all declared as a part'() {
        given:
        byte[] template = WordTemplateBuilder.template().table(rows).build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Declared([
            new PlacedFieldBuilder()
                .name('group')
                .places([body(startParagraph)])
                .fields([new PlacedField.Text('name', [body(itemParagraph)])])
                .build()
        ])

        where:
        rows                                                            || startParagraph | itemParagraph
        [[['{{#group}}', '{{name}}', '{{/group}}']]]                    || 1              | 2
        [['{{#group}}', '{{name}}', '{{/group}}']]                      || 1              | 2
        [['{{#group}}', ''], ['{{name}}', ''], ['{{/group}}', '']]      || 1              | 3
    }

    def 'fields in a table nested in a table cell are declared after the paragraphs of the outer cell'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .table([['Outer {{outer}}', 'fixed']])
                .nestedTable([['Inner {{inner}}']])
                .build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Declared([new PlacedField.Text('outer', [body(1)]), new PlacedField.Text('inner', [body(2)])])
    }

    def 'a misplacement in a nested table counts the paragraphs of the nested cells in document order'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .table([['Outer', 'fixed']])
                .nestedTable([['{{#x}} tail']])
                .build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, Locations.body(2))
    }

    def 'a part whose markers sit in different containers is misplaced at the start marker'() {
        when:
        WordInspection result = inspect(template.build())

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, Locations.body(paragraph))

        where:
        template                     || paragraph
        SpanningTemplate.BODY_TO_CELL || 2
        SpanningTemplate.CELL_TO_BODY || 1
        SpanningTemplate.TWO_TABLES   || 1
    }

    def 'a part between paragraph markers holding a table and a content control is declared'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{#group}}')
                .table([['{{name}}']])
                .contentControl('Note {{name}}')
                .paragraph('{{/group}}')
                .build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Declared([
            new PlacedFieldBuilder()
                .name('group')
                .places([body(1)])
                .fields([new PlacedField.Text('name', [body(2), body(3)])])
                .build()
        ])
    }

    def 'a content control in the start or end marker row of a row part is misplaced at the marker paragraph or at the control paragraph when it holds a marker'() {
        given:
        byte[] template = UnsupportedContainerTemplates.markerRowControl(markerRow, controlText)

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(reason, Locations.body(paragraph))

        where:
        [markerRow, controlText] << [MarkerRow.values().toList(), ['note', '{{other}}']].combinations()
        reason = controlText == 'note' ? WordPlacementRefusal.PART_MARKER_NOT_ALONE : WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER
        paragraph = controlText == 'note' ? markerRow.markerParagraph : markerRow.paragraphOrdinal
    }

    def 'a marker in a container the library does not walk is misplaced at the host paragraph'() {
        given:
        byte[] template = UnsupportedContainerTemplates.hosting(container, '{{name}}')

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.body(2))

        where:
        container << UnsupportedContainer.values().toList()
    }

    def 'a container holding no marker or only an escaped one is declared with the walked fields only'() {
        given:
        byte[] template = UnsupportedContainerTemplates.hosting(container, text)

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Declared([new PlacedField.Text('who', [body(2)])])

        where:
        [container, text] << [UnsupportedContainer.values().toList(), ['good note', '\\{{name}}']].combinations()
    }

    def 'a marker in a top level inline content control or a hyperlink run is still walked'() {
        given:
        byte[] template = host.paragraph(WordTemplateBuilder.template(), 'Dear ', '{{name}}', '!').build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Declared([new PlacedField.Text('name', [body(1)])], host.relationships())

        where:
        host << InlineHost.values().toList()
    }

    def 'a block element the walk leaves out that holds a marker is misplaced and takes one paragraph position'() {
        given:
        byte[] template = UnsupportedContainerTemplates.blockHosting(place, '{{name}}', 'After')

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.body(place.hostParagraph))

        where:
        place << BlockContainerPlace.values().toList()
    }

    def 'a block element the walk leaves out that holds no marker takes no paragraph position and is not declared from'() {
        given:
        byte[] template = UnsupportedContainerTemplates.blockHosting(place, text, 'After {{late')

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.body(place.hostParagraph)).inspection()

        where:
        [place, text] << [BlockContainerPlace.values().toList(), ['good note', '\\{{name}}']].combinations()
    }

    def 'a marker in a footnote, an endnote or a comment is misplaced at the note and the paragraph holding it'() {
        given:
        byte[] template = kind.template([['first'], ['second', 'Marker {{name}}']])

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.at(kind.story, 2, 2))

        where:
        kind << NoteKind.values().toList()
    }

    def 'a note holding no marker or only an escaped one is declared with the body fields only'() {
        given:
        byte[] template = kind.template([['first'], ['second', text]])

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Declared([new PlacedField.Text('who', [body(1)])])

        where:
        [kind, text] << [NoteKind.values().toList(), ['good note', 'Escaped \\{{name}}']].combinations()
    }

    def 'a part start marker beside anything but blank text and bookmarks is misplaced as not alone'() {
        when:
        WordInspection result = inspect(companion.besidePartStart())

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, Locations.body(2))

        where:
        companion << MarkerCompanion.beside()
    }

    def 'a part start marker beside only blank text, bookmarks, spelling marks and page break marks is declared'() {
        when:
        WordInspection result = inspect(companion.besidePartStart())

        then:
        result == new WordInspection.Declared([
            new PlacedFieldBuilder()
                .name('group')
                .places([body(2)])
                .fields([new PlacedField.Text('name', [body(3)])])
                .build()
        ])

        where:
        companion << MarkerCompanion.harmless()
    }

    def 'a placeholder cannot span a run wrapper that is a barrier and does not close'() {
        when:
        WordInspection result = inspect(UnsupportedContainerTemplates.barrier(container))

        then:
        result == new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.body(2)).inspection()

        where:
        container << UnsupportedContainer.barriers()
    }

    def 'a part start marker in a row beside a cell holding anything but blank text is misplaced at the start marker'() {
        given:
        byte[] template = WordTemplateBuilder.template().table(rows).build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, Locations.body(paragraph))

        where:
        rows                                                              || paragraph
        [['{{title}}', '{{#lines}}', '{{name}}', '{{/lines}}']]           || 2
        [['{{#lines}}', '{{name}}', '{{/lines}}', '{{title}}']]           || 1
        [['Total', '{{#lines}}', '{{name}}', '{{/lines}}']]               || 2
        [['{{#lines}}', '{{name}}', '{{/lines}}', ['Total', '']]]         || 1
    }

    def 'a part start marker in a row beside cells holding only blank text is declared as a part'() {
        given:
        byte[] template = WordTemplateBuilder.template().table([['   ', '{{#lines}}', '{{name}}', '{{/lines}}', '']]).build()

        when:
        WordInspection result = inspect(template)

        then:
        result == new WordInspection.Declared([
            new PlacedFieldBuilder()
                .name('lines')
                .places([body(2)])
                .fields([new PlacedField.Text('name', [body(3)])])
                .build()
        ])
    }
}
