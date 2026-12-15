package org.libprunus.document.word.template

import static org.libprunus.document.template.fixture.RefusedMarkers.named

import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.fixture.RefusedMarkers
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.PageKind
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordPlacementRefusal
import org.libprunus.document.word.inspection.fixture.RejectedTemplates
import org.libprunus.document.word.structure.WordStory
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.structure.fixture.NoteKind
import org.libprunus.document.word.structure.fixture.PagePlacement
import org.libprunus.document.word.template.fixture.BlockContainerPlace
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.GrammarRefusals
import org.libprunus.document.word.template.fixture.MarkerCompanion
import org.libprunus.document.word.template.fixture.MarkerRow
import org.libprunus.document.word.template.fixture.PartValues
import org.libprunus.document.word.template.fixture.SpanningTemplate
import org.libprunus.document.word.template.fixture.UnsupportedContainer
import org.libprunus.document.word.template.fixture.UnsupportedContainerTemplates
import org.libprunus.document.word.template.fixture.WordRefusalBuilder
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class WordTemplatesFillRefusalIntegrationSpec extends Specification {
    private static byte[] summaryTemplate() {
        WordTemplateBuilder.template()
                .paragraph('Summary {{name}}')
                .paragraph('{{#group}}')
                .paragraph('{{label}}')
                .paragraph('{{/group}}')
                .build()
    }

    private static TemplateValues.Builder item(String label) {
        TemplateValues.builder().text('label', label)
    }

    def 'values that do not match the template are returned as unfilled naming the value and nothing is written'() {
        when:
        FillRun run = FillRun.of(summaryTemplate(), values)

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(reason, position)
            run.bytes.length == 0
        }

        where:
        values                                                                                                          || reason                            | position
        TemplateValues.builder().part('group', [item('a').build()]).build()                                             || WordValueRefusal.MISSING_VALUE      | ValuePosition.ROOT.member('name')
        TemplateValues.builder().text('name', 'x').text('colour', 'green').part('group', []).build()                    || WordValueRefusal.UNDECLARED_VALUE   | ValuePosition.ROOT.member('colour')
        TemplateValues.builder().part('name', [item('a').build()]).part('group', []).build()                            || WordValueRefusal.WRONG_KIND         | ValuePosition.ROOT.member('name')
        TemplateValues.builder().text('name', 'x').text('group', 'a').build()                                           || WordValueRefusal.WRONG_KIND         | ValuePosition.ROOT.member('group')
        TemplateValues.builder().text('name', 'x').part('group', [TemplateValues.builder().build()]).build()            || WordValueRefusal.MISSING_VALUE      | ValuePosition.ROOT.member('group').index(0).member('label')
        TemplateValues.builder().text('name', 'x').part('group', [item('a').build(), item('b').text('size', 's').build()]).build() || WordValueRefusal.UNDECLARED_VALUE | ValuePosition.ROOT.member('group').index(1).member('size')
        TemplateValues.builder().text('name', 'x').part('group', [item('a').build(), TemplateValues.builder().build()]).build()     || WordValueRefusal.MISSING_VALUE      | ValuePosition.ROOT.member('group').index(1).member('label')
        TemplateValues.builder().text('name', 'x').part('group', [TemplateValues.builder().part('label', []).build()]).build()      || WordValueRefusal.WRONG_KIND         | ValuePosition.ROOT.member('group').index(0).member('label')
    }

    def 'when several values do not match the first in declaration order is reported'() {
        when:
        FillRun run = FillRun.of(summaryTemplate(), TemplateValues.builder().part('name', []).text('group', 'a').build())

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.WRONG_KIND, ValuePosition.ROOT.member('name'))
            run.bytes.length == 0
        }
    }

    def 'when several items do not match the first in item order is reported'() {
        given:
        TemplateValues values = TemplateValues.builder()
                .text('name', 'x')
                .part('group', [item('a').build(), TemplateValues.builder().build(), TemplateValues.builder().build()])
                .build()

        when:
        FillRun run = FillRun.of(summaryTemplate(), values)

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.MISSING_VALUE, ValuePosition.ROOT.member('group').index(1).member('label'))
            run.bytes.length == 0
        }
    }

    def 'an input that is not accepted is returned as rejected with the cause and nothing is written'() {
        when:
        FillRun run = FillRun.of(rejected.bytes, TemplateValues.builder().build(), rejected.limits)

        then:
        verifyAll {
            run.result == new WordFill.Rejected(rejected.rejection)
            run.bytes.length == 0
        }

        where:
        rejected << RejectedTemplates.rejected()
    }

    def 'a template that does not parse is returned with the reason, the marker names and the location and nothing is written'() {
        given:
        byte[] template = WordTemplateBuilder.documentOf(refusal.paragraphs)
        def values = TemplateValues.builder().build()

        when:
        FillRun run = GrammarRefusals.usesScalarLists(reason) ?
                FillRun.ofScalarLists(template, values) : FillRun.of(template, values)

        then:
        verifyAll {
            run.result == new WordRefusalBuilder().reason(reason).marker(RefusedMarkers.BY_REASON[reason]).location(Locations.body(refusal.paragraph)).fill()
            run.bytes.length == 0
        }

        where:
        reason << GrammarRefusals.BY_REASON.keySet()
        refusal = GrammarRefusals.BY_REASON[reason]
    }

    def 'a refused marker names its fields trimmed of the spaces inside its braces when filled'() {
        when:
        FillRun run = FillRun.of(WordTemplateBuilder.documentOf(refusal.paragraphs), TemplateValues.builder().build())

        then:
        verifyAll {
            run.result == new WordRefusalBuilder().reason(reason).marker(RefusedMarkers.BY_REASON[reason]).location(Locations.body(refusal.paragraph)).fill()
            run.bytes.length == 0
        }

        where:
        reason << GrammarRefusals.PADDED.keySet()
        refusal = GrammarRefusals.PADDED[reason]
    }

    def 'a template that does not parse or cannot hold its markers is returned with the reason and the location and nothing is written'() {
        given:
        WordTemplateBuilder builder = WordTemplateBuilder.template()
        paragraphs.each { builder.paragraph(it) }
        if (headerText != null) builder.header(headerText)
        if (footerText != null) builder.footer(footerText)

        when:
        FillRun run = FillRun.of(builder.build(), TemplateValues.builder().build())

        then:
        verifyAll {
            run.result == expected
            run.bytes.length == 0
        }

        where:
        paragraphs                                              | headerText   | footerText   || expected
        ['a', '{{/batch}} {{b']                                 | null         | null         || new WordRefusalBuilder().reason(TemplateRefusal.UNEXPECTED_PART_END).marker(named('batch')).location(Locations.body(2)).fill()
        ['x']                                                   | null         | 'tail {{name' || new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.at(WordStory.FOOTER_DEFAULT, 1, 1)).fill()
        ['intro', 'Group {{#group}}', '{{name}}', '{{/group}}'] | null         | null         || new WordFill.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, Locations.body(2))
        ['body {{name}}']                                       | '{{#group}}' | null         || new WordFill.Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, Locations.at(WordStory.HEADER_DEFAULT, 1, 1))
        ['body {{name}}']                                       | null         | '{{#group}}' || new WordFill.Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, Locations.at(WordStory.FOOTER_DEFAULT, 1, 1))
    }

    def 'a marker in a header or footer of a later section is returned at the story and section of that part'() {
        given:
        WordTemplateBuilder builder = WordTemplateBuilder.template().paragraph('one').sectionBreak().paragraph('two {{name}}')
        placement.add(builder, 2, kind, '{{#group}}')

        when:
        FillRun run = FillRun.of(builder.build(), TemplateValues.builder().build())

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, Locations.at(story, 2, 1))
            run.bytes.length == 0
        }

        where:
        [placement, kind] << [PagePlacement.values().toList(), PageKind.values().toList()].combinations()
        story = placement.story(kind)
    }

    def 'a part whose markers sit in different containers is returned as misplaced at the start marker and nothing is written'() {
        when:
        FillRun run = FillRun.of(template.build(), TemplateValues.builder().part('group', []).build())

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, Locations.body(paragraph))
            run.bytes.length == 0
        }

        where:
        template                     || paragraph
        SpanningTemplate.BODY_TO_CELL || 2
        SpanningTemplate.CELL_TO_BODY || 1
        SpanningTemplate.TWO_TABLES   || 1
    }

    def 'a marker in a container the library does not walk is returned as misplaced at the host paragraph and nothing is written'() {
        given:
        byte[] template = UnsupportedContainerTemplates.hosting(container, '{{name}}')

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('who', 'Nora').text('name', 'x').build())

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.body(2))
            run.bytes.length == 0
        }

        where:
        container << UnsupportedContainer.values().toList()
    }

    def 'a content control in the start or end marker row of a row part is returned as misplaced at the marker paragraph or at the control paragraph when it holds a marker'() {
        given:
        byte[] template = UnsupportedContainerTemplates.markerRowControl(markerRow, controlText)

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().part('group', []).build())

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(reason, Locations.body(paragraph))
            run.bytes.length == 0
        }

        where:
        [markerRow, controlText] << [MarkerRow.values().toList(), ['note', '{{other}}']].combinations()
        reason = controlText == 'note' ? WordPlacementRefusal.PART_MARKER_NOT_ALONE : WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER
        paragraph = controlText == 'note' ? markerRow.markerParagraph : markerRow.paragraphOrdinal
    }

    def 'a block element the walk leaves out that holds a marker is returned as misplaced at its paragraph position'() {
        given:
        byte[] template = UnsupportedContainerTemplates.blockHosting(place, '{{name}}', 'After')

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('who', 'Nora').build())

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.body(place.hostParagraph))
            run.bytes.length == 0
        }

        where:
        place << BlockContainerPlace.values().toList()
    }

    def 'a block element the walk leaves out that holds no marker is kept and takes no paragraph position'() {
        given:
        byte[] template = UnsupportedContainerTemplates.blockHosting(place, text, 'After {{late')

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('who', 'Nora').build())

        then:
        verifyAll {
            run.result == new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.body(place.hostParagraph)).fill()
            run.bytes.length == 0
        }

        where:
        [place, text] << [BlockContainerPlace.values().toList(), ['good note', '\\{{name}}']].combinations()
    }

    def 'a block element the walk leaves out that holds no marker survives a fill'() {
        given:
        byte[] template = UnsupportedContainerTemplates.blockHosting(place, 'good note', 'After')

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('who', 'Nora').build())

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            OutputPackage.documentXml(run.bytes).contains('customXml')
            OutputPackage.documentXml(run.bytes).contains('good note')
            !OutputPackage.documentXml(run.bytes).contains('{{who}}')
        }

        where:
        place << BlockContainerPlace.values().toList()
    }

    def 'a marker in a footnote, an endnote or a comment is returned as misplaced at the note and paragraph holding it'() {
        given:
        byte[] template = kind.template([['first'], ['second', 'Marker {{name}}']])

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('who', 'Nora').build())

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.at(kind.story, 2, 2))
            run.bytes.length == 0
        }

        where:
        kind << NoteKind.values().toList()
    }

    def 'a note holding no marker or only an escaped one is neither filled nor changed'() {
        given:
        byte[] template = kind.template([['first'], ['second', text]])

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('who', 'Nora').build())

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            new String(OutputPackage.entryBytes(run.bytes, kind.entryName), 'UTF-8').contains(text)
            WordReadback.of(run.bytes).bodyTexts() == ['Body Nora']
        }

        where:
        [kind, text] << [NoteKind.values().toList(), ['good note', 'Escaped \\{{name}}']].combinations()
    }

    def 'a part start marker beside anything but blank text and bookmarks is returned as not alone'() {
        when:
        FillRun run = FillRun.of(companion.besidePartStart(), TemplateValues.builder().part('group', [PartValues.named('Nora')]).build())

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, Locations.body(2))
            run.bytes.length == 0
        }

        where:
        companion << MarkerCompanion.beside()
    }

    def 'a part start marker beside only blank text, bookmarks, spelling marks and page break marks is filled per item'() {
        when:
        FillRun run = FillRun.of(companion.besidePartStart(),
                TemplateValues.builder().part('group', [PartValues.named('Nora'), PartValues.named('Paula')]).build())

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            WordReadback.of(run.bytes).bodyTexts() == ['Intro', 'Nora', 'Paula']
        }

        where:
        companion << MarkerCompanion.harmless()
    }

    def 'a placeholder cannot span a run wrapper that is a barrier and fill returns it as not closed and writes nothing'() {
        when:
        FillRun run = FillRun.of(UnsupportedContainerTemplates.barrier(container), TemplateValues.builder().build())

        then:
        verifyAll {
            run.result == new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.body(2)).fill()
            run.bytes.length == 0
        }

        where:
        container << UnsupportedContainer.barriers()
    }

    def 'a part start marker in a row beside a cell holding anything but blank text is returned as misplaced at the start marker'() {
        given:
        byte[] template = WordTemplateBuilder.template().table(rows).build()
        TemplateValues values = TemplateValues.builder().text('title', 'Notes').part('lines', [PartValues.named('a')]).build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, Locations.body(paragraph))
            run.bytes.length == 0
        }

        where:
        rows                                                     || paragraph
        [['{{title}}', '{{#lines}}', '{{name}}', '{{/lines}}']]  || 2
        [['{{#lines}}', '{{name}}', '{{/lines}}', '{{title}}']]  || 1
        [['Total', '{{#lines}}', '{{name}}', '{{/lines}}']]      || 2
    }

    def 'a part start marker in a row beside cells holding only blank text copies the row once per item'() {
        given:
        byte[] template = WordTemplateBuilder.template().table([['   ', '{{#lines}}', '{{name}}', '{{/lines}}', '']]).build()
        TemplateValues values = TemplateValues.builder().part('lines', [PartValues.named('a'), PartValues.named('b')]).build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            run.readback().tableTexts()[0].collect { row -> row*.trim().findAll { !it.isEmpty() } } == [['a'], ['b']]
            run.readback().tableTexts()[0].size() == 2
        }
    }
}
