package org.libprunus.document.word

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.FillRun
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.PartValues
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import spock.lang.Specification

class WordTemplatesPartsFillIntegrationSpec extends Specification {

    def 'paragraphs between the part markers are copied once per item in order and the marker paragraphs are gone'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{#group}}')
                .paragraph([text: '{{name}}', bold: true], ' totals {{amount}}')
                .paragraph('Closing')
                .paragraph('{{/group}}')
                .paragraph('Outro')
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('group', [PartValues.group('Nora', '3'), PartValues.group('Paula', '5')])
                .build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['Intro', 'Nora totals 3', 'Closing', 'Paula totals 5', 'Closing', 'Outro']
            result.propertyValuesOver(1, 'Nora', 'formatting') == ['bold']
            result.propertyValuesOver(3, 'Paula', 'formatting') == ['bold']
            result.propertyValuesOver(3, ' totals 5', 'formatting') == ['plain']
        }
    }

    def 'a part with no items leaves neither its paragraphs nor its markers'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{#group}}')
                .paragraph('{{name}} totals {{amount}}')
                .paragraph('{{/group}}')
                .paragraph('Outro')
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().part('group', []).build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.bodyTexts() == ['Intro', 'Outro']
    }

    def 'a part item field and a top level field of the same name are filled from their own values'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('Summary {{name}}')
                .paragraph('{{#group}}')
                .paragraph('Group {{name}}')
                .paragraph('{{/group}}')
                .build()
        TemplateValues values = TemplateValues.builder()
                .text('name', 'Omar')
                .part('group', [TemplateValues.builder().text('name', 'Nora').build()])
                .build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.bodyTexts() == ['Summary Omar', 'Group Nora']
    }

    def 'rows between marker rows are copied once per item and the marker rows are gone'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .table([['Group', 'Amount'], ['{{#group}}', ''], ['{{name}}', '{{amount}}'], ['{{/group}}', ''], ['Total', 'n/a']])
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('group', [PartValues.group('Nora', '3'), PartValues.group('Paula', '5')])
                .build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.filledCells(0) == [['Group', 'Amount'], ['Nora', '3'], ['Paula', '5'], ['Total', 'n/a']]
    }

    def 'a row holding both part markers is copied once per item'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .table([['Group', 'Amount', '', ''], ['{{#group}}', '{{name}}', '{{amount}}', '{{/group}}']])
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('group', [PartValues.group('Nora', '3'), PartValues.group('Paula', '5')])
                .build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.filledCells(0) == [['Group', 'Amount'], ['Nora', '3'], ['Paula', '5']]
    }

    def 'table rows of a part with no items vanish and the other rows stay'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .table([['Group', 'Amount'], ['{{#group}}', ''], ['{{name}}', '{{amount}}'], ['{{/group}}', ''], ['Total', 'n/a']])
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().part('group', []).build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.filledCells(0) == [['Group', 'Amount'], ['Total', 'n/a']]
    }

    def 'a part whose markers are in different cells of one row removes that row when there are no items'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .table([['Group', 'Amount', ''], ['{{#group}}', '{{name}}', '{{/group}}'], ['Total', 'n/a', '']])
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().part('group', []).build())

        then:
        WordReadback.of(run.bytes).filledCells(0) == [['Group', 'Amount'], ['Total', 'n/a']]
    }

    def 'part markers in one cell copy the paragraphs between them within that cell'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .table([[['Groups', '{{#group}}', '{{name}}', '{{/group}}', 'End']]])
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('group', [nameOnly('Nora'), nameOnly('Paula')])
                .build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.tableTexts() == [[['Groups\nNora\nPaula\nEnd']]]
    }

    def 'part markers in one cell with no items leave the other paragraphs of the cell'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .table([[['Groups', '{{#group}}', '{{name}}', '{{/group}}', 'End']]])
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().part('group', []).build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.tableTexts() == [[['Groups\nEnd']]]
    }

    private static TemplateValues nameOnly(String name) {
        TemplateValues.builder().text('name', name).build()
    }

    def 'a part between paragraph markers copies a table and a content control per item in order'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{#group}}')
                .table([['{{name}}']])
                .contentControl('Note {{name}}')
                .paragraph('{{/group}}')
                .paragraph('Outro')
                .build()
        TemplateValues values = TemplateValues.builder().part('group', [nameOnly('Nora'), nameOnly('Paula')]).build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyOutline == ['P:Intro', 'T', 'S:Note Nora', 'T', 'S:Note Paula', 'P:Outro']
            result.tableTexts() == [[['Nora']], [['Paula']]]
        }
    }

    def 'a part holding a table and a content control leaves neither for zero items'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{#group}}')
                .table([['{{name}}']])
                .contentControl('Note {{name}}')
                .paragraph('{{/group}}')
                .paragraph('Outro')
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().part('group', []).build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyOutline == ['P:Intro', 'P:Outro']
            result.tables.isEmpty()
            result.contentControlTexts.isEmpty()
        }
    }

    def 'a body made only of one part with no items keeps one empty paragraph and its section properties'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{#group}}')
                .paragraph('{{name}}')
                .paragraph('{{/group}}')
                .footer('Page')
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().part('group', []).build())

        then:
        String xml = OutputPackage.documentXml(run.bytes)
        verifyAll {
            run.result == new WordFill.Filled()
            run.readback().body.size() == 1
            run.readback().bodyTexts() == ['']
            xml.contains('<w:sectPr')
            xml.contains('<w:footerReference')
        }
    }
}
