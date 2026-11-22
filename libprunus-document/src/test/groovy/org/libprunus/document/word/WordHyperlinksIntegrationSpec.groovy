package org.libprunus.document.word

import static org.libprunus.document.word.fixture.Locations.body

import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.FillRun
import org.libprunus.document.word.fixture.LinkTarget
import org.libprunus.document.word.fixture.Locations
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.PartValues
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordRefusalBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import spock.lang.Specification

class WordHyperlinksIntegrationSpec extends Specification {
    private static final List<Map<String, Object>> FILL_SHAPES = [
        [before: 'Dear ', runs: ['{{name}}'], after: '!', paragraph: 'Dear Alpha!', link: 'Alpha'],
        [before: 'Go ', runs: ['see {{name}} now'], after: ' on', paragraph: 'Go see Alpha now on', link: 'see Alpha now'],
        [before: 'Go ', runs: ['see {{na', 'me}} now'], after: ' on', paragraph: 'Go see Alpha now on', link: 'see Alpha now'],
        [before: 'Hi {{name}}, ', runs: ['{{name}}'], after: '', paragraph: 'Hi Alpha, Alpha', link: 'Alpha']
    ]

    private static List<Map<String, Object>> linkIdentities(byte[] docx) {
        OutputPackage.hyperlinks(docx).collect { it.subMap(['id', 'anchor']) }
    }

    def 'a marker in a template hyperlink is filled inside the link which keeps its target and its text order'() {
        given:
        byte[] template = shape.with { target.paragraph(WordTemplateBuilder.template().paragraph('Intro'), before, runs, after).build() }

        when:
        byte[] output = FillRun.of(template, TemplateValues.builder().text('name', 'Alpha').build()).bytes

        then:
        verifyAll {
            WordReadback.of(output).bodyTexts() == ['Intro', shape.paragraph]
            OutputPackage.hyperlinks(output)*.text == [shape.link]
            linkIdentities(output) == linkIdentities(template)
            linkIdentities(output).size() == 1
            OutputPackage.relationshipsOfType(output, BaseTemplates.HYPERLINK_RELATIONSHIP).size() == OutputPackage.relationshipsOfType(template, BaseTemplates.HYPERLINK_RELATIONSHIP).size()
            !OutputPackage.documentXml(output).contains('{{')
        }

        where:
        [target, shape] << [LinkTarget.values().toList(), FILL_SHAPES].combinations()
    }

    def 'a marker in a template hyperlink is declared whole or split across the runs of the link'() {
        given:
        byte[] template = shape.with { target.paragraph(WordTemplateBuilder.template().paragraph('Intro'), before, runs, after).build() }

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([new PlacedField.Text('name', Collections.nCopies((shape.before + shape.runs.join() + shape.after).count('{{'), body(2)))])

        where:
        [target, shape] << [LinkTarget.values().toList(), FILL_SHAPES].combinations()
    }

    def 'a marker that opens outside a hyperlink and closes inside it or the reverse does not parse and nothing is written'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Intro').hyperlinkParagraph(before, runs, after).build()

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())
        FillRun run = FillRun.of(template, TemplateValues.builder().build())

        then:
        verifyAll {
            inspected == new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.body(2)).inspection()
            run.result == new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.body(2)).fill()
            run.bytes.length == 0
        }

        where:
        before   | runs           | after
        'x {{na' | ['me}} y']     | ''
        ''       | ['x {{na']     | 'me}} y'
        'x {{na' | ['me', '}} y'] | ''
    }

    def 'a part start marker in a hyperlink is misplaced at the paragraph of the link and fill returns the same without writing'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Intro').hyperlinkParagraph('', runs, '').build()

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())
        FillRun run = FillRun.of(template, TemplateValues.builder().part('group', []).build())

        then:
        verifyAll {
            inspected == new WordInspection.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, Locations.body(2))
            run.result == new WordFill.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, Locations.body(2))
            run.bytes.length == 0
        }

        where:
        runs << [['{{#group}}'], ['{{#gr', 'oup}}']]
    }

    def 'a part end marker in a hyperlink is misplaced at the paragraph of the part start marker'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{#group}}')
                .paragraph('{{name}}')
                .hyperlinkParagraph('', '{{/group}}', '')
                .build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, Locations.body(1))
    }

    def 'a markdown value with blocks cannot go inside a hyperlink and nothing is written'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Intro').hyperlinkParagraph('', '{{note}}', '').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', markdown).build())

        then:
        verifyAll {
            run.result == new WordFill.Unfilled(WordValueRefusal.BLOCKS_NOT_ALONE, 'note')
            run.bytes.length == 0
        }

        where:
        markdown << ['# Title', '- a', '> quote', '```\ncode\n```', 'a\n\nb', '[word][r]\n\n[r]: https://example.org/inner']
    }

    def 'an inline markdown value with its own link inside a template hyperlink writes the link as its words only and keeps the emphasis'() {
        given:
        byte[] template = target.paragraph(WordTemplateBuilder.template().paragraph('Intro'), '', '{{note}}', '').build()

        when:
        byte[] output = FillRun.of(template, TemplateValues.builder().markdown('note', markdown).build()).bytes

        then:
        verifyAll {
            OutputPackage.hyperlinks(output)*.text == [expectedText]
            OutputPackage.hyperlinks(output)*.italicText == ['first']
            OutputPackage.hyperlinks(output)*.tooltip == [null]
            linkIdentities(output) == linkIdentities(template)
            OutputPackage.relationshipsOfType(output, BaseTemplates.HYPERLINK_RELATIONSHIP)*.target.sort() ==
                    OutputPackage.relationshipsOfType(template, BaseTemplates.HYPERLINK_RELATIONSHIP)*.target.sort()
            !OutputPackage.relationshipsOfType(output, BaseTemplates.HYPERLINK_RELATIONSHIP).any { it.target == 'https://example.org/inner' }
            !OutputPackage.documentXml(output).contains('inner-tip')
        }

        where:
        target                  | markdown                                                  || expectedText
        LinkTarget.RELATIONSHIP | '*first* [second](https://example.org/inner "inner-tip")' || 'first second'
        LinkTarget.RELATIONSHIP | '*first* <https://example.org/inner>'                     || 'first https://example.org/inner'
        LinkTarget.RELATIONSHIP | '*first* https://example.org/inner'                       || 'first https://example.org/inner'
        LinkTarget.ANCHOR       | '*first* [second](https://example.org/inner "inner-tip")' || 'first second'
        LinkTarget.ANCHOR       | '*first* <https://example.org/inner>'                     || 'first https://example.org/inner'
        LinkTarget.ANCHOR       | '*first* https://example.org/inner'                       || 'first https://example.org/inner'
    }

    def 'the same inline markdown value outside a template hyperlink adds a hyperlink of its own beside the template one'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Intro {{note}}').hyperlinkParagraph('', 'fixed', '').build()

        when:
        byte[] output = FillRun.of(template, TemplateValues.builder().markdown('note', '*first* [second](https://example.org/inner "inner-tip")').build()).bytes

        then:
        verifyAll {
            WordReadback.of(output).bodyTexts() == ['Intro first second', 'fixed']
            OutputPackage.hyperlinks(output)*.text == ['second', 'fixed']
            OutputPackage.hyperlinks(output)*.target == ['https://example.org/inner', 'https://example.com/p']
            OutputPackage.hyperlinks(output)*.targetMode == ['External', 'External']
            OutputPackage.hyperlinks(output)*.tooltip == ['inner-tip', null]
        }
    }

    def 'each copy of a part paragraph holding a hyperlink keeps the link and its target'() {
        given:
        byte[] template = target.paragraph(
                WordTemplateBuilder.template().paragraph('Intro').paragraph('{{#group}}'), 'Item ', '{{name}}', ' ok')
                .paragraph('{{/group}}')
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('group', [PartValues.named('Alpha'), PartValues.named('Beta'), PartValues.named('Gamma')])
                .build()

        when:
        byte[] output = FillRun.of(template, values).bytes

        then:
        List<Map<String, Object>> templateLinks = linkIdentities(template)
        verifyAll {
            WordReadback.of(output).bodyTexts() == ['Intro', 'Item Alpha ok', 'Item Beta ok', 'Item Gamma ok']
            OutputPackage.hyperlinks(output)*.text == ['Alpha', 'Beta', 'Gamma']
            linkIdentities(output) == [templateLinks[0], templateLinks[0], templateLinks[0]]
            templateLinks.size() == 1
        }

        where:
        target << LinkTarget.values().toList()
    }
}
