package org.libprunus.document.word.template

import org.libprunus.document.template.TemplateValue
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.UnsupportedContainer
import org.libprunus.document.word.template.fixture.UnsupportedContainerTemplates
import spock.lang.Specification

class WordTemplatesFillIntegrationSpec extends Specification {

    def 'a text value replaces its placeholder and the surrounding text stays'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Dear {{name}}, welcome.').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['Dear Nora, welcome.']
            !result.bodyTexts().any { it.contains('{{') || it.contains('}}') }
        }
    }

    def 'repeats the formatted scalar paragraph with its root field or replaces a hidden container once'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('Before')
                .paragraph([text: '{{title}} {{items[]}}', bold: true])
                .paragraph('After').build()
        def values = TemplateValues.builder().text('title', 'Item').put('items', items).build()

        when:
        def output = FillRun.ofScalarLists(template, values).readback()

        then:
        output.bodyTexts() == ['Before'] + expected + ['After']

        where:
        items                                                                                         || expected
        new TemplateValue.ScalarList([new TemplateValue.Text('A'), new TemplateValue.Scalar.Hidden()]) || ['Item A', 'Item Unavailable']
        new TemplateValue.ScalarList([])                                                              || []
        new TemplateValue.Scalar.Hidden()                                                             || ['Unavailable']
    }

    def 'one field used twice is filled everywhere and a value that looks like a placeholder is written literally'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{a}} and {{b}} and {{a}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('a', 'Nora').text('b', '{{a}}').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.bodyTexts() == ['Nora and {{a}} and Nora']
    }

    def 'an escaped opening brace pair is written as the literal marker and nothing is substituted'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Write \\{{name}} for the marker').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.bodyTexts() == ['Write {{name}} for the marker']
    }

    def 'the replacement takes the formatting of the run where the placeholder starts and the text around keeps its own'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph(
                [text: 'Dear ', italic: true],
                [text: '{{na', bold: true],
                [text: 'me}}', italic: true],
                ' end')
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['Dear Nora end']
            result.propertyValuesOver(0, 'Nora', 'formatting') == ['bold']
            result.propertyValuesOver(0, 'Dear ', 'formatting') == ['italic']
            result.propertyValuesOver(0, ' end', 'formatting') == ['plain']
        }
    }

    def 'a placeholder inside one formatted run is replaced with that formatting and the rest of the run is kept'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph([text: 'Total: {{amount}} due', bold: true]).build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('amount', '12').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['Total: 12 due']
            result.propertyValuesOver(0, 'Total: 12 due', 'formatting') == ['bold']
        }
    }

    def 'a placeholder split across two runs is replaced wherever the split falls'() {
        given:
        String text = 'Hello {{name}}!'
        byte[] template = WordTemplateBuilder.template().paragraph(text.substring(0, splitAt), text.substring(splitAt)).build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.bodyTexts() == ['Hello Nora!']

        where:
        splitAt << (1..14).toList()
    }

    def 'a placeholder whose every character is its own run is replaced'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph(*'Hello {{name}}!'.toList()).build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.bodyTexts() == ['Hello Nora!']
    }

    def 'each line break of a text value becomes one break whatever the line ending is'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Note: {{note}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('note', value).build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ["Note: ${expectedText}".toString()]
            result.body[0].breaks == expectedBreaks
        }

        where:
        value        || expectedText | expectedBreaks
        'a\nb'       || 'a\nb'       | 1
        'a\r\nb'     || 'a\nb'       | 1
        'a\rb'       || 'a\nb'       | 1
        'a\n\nb'     || 'a\n\nb'     | 2
        'a\r\n\r\nb' || 'a\n\nb'     | 2
        'a\r\rb'     || 'a\n\nb'     | 2
        'a\n\rb'     || 'a\n\nb'     | 2
        'a\r\n\nb'   || 'a\n\nb'     | 2
        'ab'         || 'ab'         | 0
    }

    def 'a table cell is filled'() {
        given:
        byte[] template = WordTemplateBuilder.template().table([['Place', '{{place}}']]).build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('place', 'Omar').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        result.tableTexts() == [[['Place', 'Omar']]]
    }

    def 'headers and footers are filled with the same value as the body'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('Body {{owner}}')
                .header('Header {{owner}}')
                .footer('Footer {{owner}}')
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('owner', 'Omar').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['Body Omar']
            result.headers == [['Header Omar']]
            result.footers == [['Footer Omar']]
        }
    }

    def 'a paragraph without placeholders keeps its text and formatting'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph([text: 'Plain ', italic: true], [text: 'bold', bold: true])
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['Plain bold']
            result.propertyValuesOver(0, 'Plain ', 'formatting') == ['italic']
            result.propertyValuesOver(0, 'bold', 'formatting') == ['bold']
        }
    }

    def 'a nested table inside a table cell is filled'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .table([['Outer {{place}}', 'fixed']])
                .nestedTable([['Inner {{place}}']])
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('place', 'Omar').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.nestedTables == [[['Inner Omar']]]
            result.tableTexts()[0][0][0].startsWith('Outer Omar')
            !result.tableTexts()[0][0][0].contains('{{')
        }
    }

    def 'a container holding no marker or only an escaped one is filled normally and kept'() {
        given:
        byte[] template = UnsupportedContainerTemplates.hosting(container, text)

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('who', 'Nora').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts()[1].startsWith('Hello Nora ')
            !result.bodyTexts()[1].contains('{{who}}')
            OutputPackage.documentXml(run.bytes).contains(container.marker)
            OutputPackage.documentXml(run.bytes).contains(text)
        }

        where:
        [container, text] << [UnsupportedContainer.values().toList(), ['good note', '\\{{name}}']].combinations()
    }

    def 'a marker in a top level inline content control is filled'() {
        given:
        byte[] template = WordTemplateBuilder.template().inlineContentControl('Dear ', '{{name}}', '!').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback.of(run.bytes).body*.inlineControlTexts == [['Nora']]
    }

    def 'a marker in a hyperlink run is filled'() {
        given:
        byte[] template = WordTemplateBuilder.template().hyperlinkParagraph('Dear ', '{{name}}', '!').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('name', 'Nora').build())

        then:
        WordReadback.of(run.bytes).bodyTexts() == ['Dear Nora!']
    }
}
