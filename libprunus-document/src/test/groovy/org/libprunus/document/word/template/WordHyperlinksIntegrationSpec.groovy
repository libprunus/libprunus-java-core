package org.libprunus.document.word.template

import static org.libprunus.document.word.structure.fixture.Locations.body

import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.ExternalRelationships
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.inspection.WordPlacementRefusal
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.LinkTarget
import org.libprunus.document.word.template.fixture.PartValues
import org.libprunus.document.word.template.fixture.WordRefusalBuilder
import org.libprunus.document.word.value.WordValueRefusal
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
        result == new WordInspection.Declared([new PlacedField.Text('name', Collections.nCopies((shape.before + shape.runs.join() + shape.after).count('{{'), body(2)))],
                new ExternalRelationships(target == LinkTarget.ANCHOR ? [] : [BaseTemplates.HYPERLINK_RELATIONSHIP]))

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
            run.result == WordFill.Unfilled.at(WordValueRefusal.BLOCKS_NOT_ALONE, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }

        where:
        markdown << ['# Title', '- a', '> quote', '```\ncode\n```', 'a\n\nb', '[word][r]\n\n[r]: https://example.org/inner']
    }

    def 'an inserted link and the surviving template segments keep independent targets and formatting'() {
        given:
        byte[] template = target.paragraph(WordTemplateBuilder.template().paragraph('Intro'), '', '{{note}}', '').build()
        def outer = OutputPackage.hyperlinks(template).first()

        when:
        byte[] output = FillRun.of(template, TemplateValues.builder().markdown('note', markdown).build()).bytes

        then:
        def links = OutputPackage.hyperlinks(output)
        verifyAll {
            links*.text == labels
            links*.italicText == emphasis
            links*.target == owners.collect { it ? outer.target : 'https://example.org/inner' }
            links*.anchor == owners.collect { it ? outer.anchor : '' }
            links*.tooltip == tips
            WordReadback.of(output).bodyTexts() == ['Intro', labels.join('')]
        }

        where:
        [target, markdown, labels, owners, emphasis, tips] << renderLinkCases()
    }

    private static List renderLinkCases() {
        def cases = [
            ['*first* [second](https://example.org/inner "inner-tip")', ['first ', 'second'], [true, false], ['first', ''], [null, 'inner-tip']],
            ['*first* <https://example.org/inner>', ['first ', 'https://example.org/inner'], [true, false], ['first', ''], [null, null]],
            ['*first* https://example.org/inner', ['first ', 'https://example.org/inner'], [true, false], ['first', ''], [null, null]],
            ['[only](https://example.org/inner)', ['only'], [false], [''], [null]],
            ['[start](https://example.org/inner) *end*', ['start', ' end'], [false, true], ['', 'end'], [null, null]]
        ]
        LinkTarget.values().collectMany { target -> cases.collect { [target] + it } }
    }

    def 'repeated template links and inserted links retain only their independently allowed targets'() {
        given:
        def builder = WordTemplateBuilder.template().paragraph('{{#items}}')
                .hyperlinkParagraph('', 'left {{value}} right', '').paragraph('{{/items}}')
        def document = builder.document
        def outer = document.paragraphs[1].CTP.hyperlinkList.first()
        def originalId = outer.id
        document.packagePart.removeRelationship(originalId)
        document.packagePart.addExternalRelationship(outerTarget, BaseTemplates.HYPERLINK_RELATIONSHIP, originalId)
        outer.tooltip = 'outer tip'
        def untouched = document.createParagraph().CTP.addNewHyperlink()
        untouched.id = originalId
        untouched.addNewR().addNewT().stringValue = 'untouched'
        def value = TemplateValues.builder().markdown('value', "[*inserted*]($innerTarget)").build()
        def template = builder.build()

        when:
        byte[] output = FillRun.of(template, TemplateValues.builder().part('items', [value, value]).build()).bytes

        then:
        def links = OutputPackage.hyperlinks(output)
        verifyAll {
            WordReadback.of(output).bodyTexts() == ['left inserted right', 'left inserted right', 'untouched']
            links*.text == labels * 2 + ['untouched']
            links*.target == targets * 2 + [outerTarget]
            links*.tooltip == tips * 2 + [null]
            OutputPackage.relationshipsOfType(output, BaseTemplates.HYPERLINK_RELATIONSHIP)*.target.toSet() ==
                    (targets + [outerTarget]).toSet()
            WordReadback.of(output).propertyValuesOver(0, 'inserted', 'formatting') == ['italic']
        }

        where:
        outerTarget             | innerTarget              || labels              | targets                                            | tips
        'https://example.com/p' | 'javascript:inner'       || ['left ', ' right'] | ['https://example.com/p', 'https://example.com/p'] | ['outer tip', 'outer tip']
        'javascript:outer'      | 'https://example.org/in' || ['inserted']        | ['https://example.org/in']                         | [null]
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
