package org.libprunus.document.word.template

import static org.libprunus.document.template.fixture.RefusedMarkers.named
import static org.libprunus.document.word.structure.fixture.Locations.body

import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.inspection.WordPlacementRefusal
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.template.fixture.ControlSpan
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.WordRefusalBuilder
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class WordContentControlsIntegrationSpec extends Specification {

    def 'a text value is filled inside a content control'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Intro').contentControl('Note {{name}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.contentControlTexts == ['Note Nora']
            result.bodyTexts() == ['Intro']
        }
    }

    def 'an inline markdown value is rendered inside a content control'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Intro').contentControl('Note {{note}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', '*good* note').build())

        then:
        WordReadback.of(run.bytes).contentControlTexts == ['Note good note']
    }

    def 'a markdown value with blocks cannot go inside a content control and nothing is written'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Intro').contentControl('{{note}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', markdown).build())

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.BLOCKS_NOT_ALONE, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }

        where:
        markdown << ['# Title', '- a', '> quote', '```\ncode\n```', 'a\n\nb']
    }

    def 'a part marker inside a content control is misplaced at the paragraph of the part start in document order'() {
        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template.build()), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, Locations.body(2))

        where:
        template << ControlSpan.values().toList()
    }

    def 'fill returns a part marker inside a content control as misplaced and writes nothing'() {
        when:
        FillRun run = FillRun.of(template.build(), TemplateValues.builder().part('group', []).build())

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, Locations.body(2))
            run.bytes.length == 0
        }

        where:
        template << ControlSpan.values().toList()
    }

    def 'an inline content control holding a placeholder inside a paragraph is filled'() {
        given:
        byte[] template = WordTemplateBuilder.template().inlineContentControl('Dear ', '{{name}}', '!').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.body*.inlineControlTexts == [['Nora']]
            result.bodyTexts() == ['Dear !']
        }
    }

    def 'placeholders in inline block and nested content controls and in a table inside one are declared'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .inlineContentControl('Dear ', '{{inline}}', '!')
                .contentControlWithTable([['{{table}}']])
                .nestedContentControl('Note {{nested}}')
                .build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
                new PlacedField.Text('inline', [body(1)]),
                new PlacedField.Text('table', [body(2)]),
                new PlacedField.Text('nested', [body(4)])])
    }

    def 'a table inside a block content control has its placeholders filled'() {
        given:
        byte[] template = WordTemplateBuilder.template().contentControlWithTable([['{{name}}', 'fixed']]).build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback.of(run.bytes).contentControlTexts == ['Nora\tfixed']
    }

    def 'a block content control nested in another has its placeholders filled'() {
        given:
        byte[] template = WordTemplateBuilder.template().nestedContentControl('Note {{name}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback.of(run.bytes).contentControlTexts == ['Note Nora']
    }

    def 'a part closed in the body followed by an end marker in a content control is refused at the control paragraph'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('a')
                .paragraph('{{#b}}')
                .paragraph('{{x}}')
                .paragraph('{{/b}}')
                .contentControl('{{/b}}')
                .build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordRefusalBuilder().reason(TemplateRefusal.UNEXPECTED_PART_END).marker(named('b')).location(Locations.body(5)).inspection()
    }
}
