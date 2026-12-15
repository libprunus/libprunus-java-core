package org.libprunus.document.text.output

import static org.libprunus.document.text.output.ReportText.*

import org.libprunus.document.rendering.ScalarKind
import org.libprunus.document.template.*
import org.libprunus.document.template.mapping.*
import org.libprunus.document.template.syntax.TemplateLimit
import org.libprunus.document.template.syntax.TemplateParser
import org.libprunus.document.template.syntax.TemplatePlacementRefusal
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.json.*
import spock.lang.Specification

class TextTemplateSyntaxIntegrationSpec extends Specification {
    def 'a scalar list copies only its physical line and preserves its actual ending or inserts LF between final copies'() {
        given:
        def source = 'before\r\n{{label}} [{{items[]}}]' + ending
        def values = TemplateValues.builder().text('label', 'L').textList('items', items).build()

        when:
        def result = TextTemplates.prepareFill(template(source), values, LIMITS, TextOutputKind.PLAIN_TEXT).prepared().fill()

        then:
        result == new TextFill.Filled('before\r\n' + expected)

        where:
        ending | items      || expected
        '\r\n' | ['a', 'b'] || 'L [a]\r\nL [b]\r\n'
        '\r'   | ['a', 'b'] || 'L [a]\rL [b]\r'
        '\n'   | ['a', 'b'] || 'L [a]\nL [b]\n'
        ''     | ['a', 'b'] || 'L [a]\nL [b]'
        '\n'   | []         || ''
    }

    def 'the first invalid prototype line selects the second list marker ahead of the overlapping part'() {
        given:
        def source = template(line + '\r\n{{b[]}}{{c[]}}')

        when:
        def inspection = TextTemplates.inspect(source, TextOutputKind.PLAIN_TEXT)

        then:
        inspection == new TextInspection.Misplaced(reason, new TemplatePosition(1, column))

        where:
        line                                  || reason                                  | column
        '{{a[]}}{{b[]}}{{#p}}{{/p}}'          || TextPlacementRefusal.MULTIPLE_LIST_MARKERS | 8
        '{{a[]}}{{#p}}{{/p}}'                 || TextPlacementRefusal.OVERLAPPING_PROTOTYPES | 8
    }

    def 'a parser placement or limit outcome reaches the text output under the same name at inspection and fill'() {
        given:
        def parsed = TemplateParser.parse(source)
        def expected = parsed instanceof TemplateParser.Parsed.Misplaced ?
                parsed.refusal().reason().name() : (parsed as TemplateParser.Parsed.Limited).limit().name()

        when:
        def bound = template(source)
        def inspection = TextTemplates.inspect(bound, TextOutputKind.PLAIN_TEXT)
        def fill = TextTemplates.prepareFill(bound, TemplateValues.builder().build(), LIMITS, TextOutputKind.PLAIN_TEXT).failure()

        then:
        verifyAll {
            expected in (TemplatePlacementRefusal.values()*.name() + TemplateLimit.values()*.name())
            (inspection instanceof TextInspection.Misplaced ? inspection.reason().name() : inspection.limit().name()) == expected
            (fill instanceof TextFill.Misplaced ? fill.reason().name() : fill.limit().name()) == expected
            !(inspection instanceof TextInspection.Declared)
        }

        where:
        source << ['{{a[]}}{{b[]}}', '{{a[]}}{{#p}}{{/p}}', 'x' * (TemplateParser.MAXIMUM_SOURCE_CHARACTERS + 1),
                   '{{v}}' * (TemplateParser.MAXIMUM_MARKERS + 1)]
    }

    def 'every neutral parser outcome has the text outcome of the same name and the text ones add only the Markdown cases'() {
        expect:
        verifyAll {
            !TemplatePlacementRefusal.values().toList().empty
            !TemplateLimit.values().toList().empty
            (TemplatePlacementRefusal.values()*.name() + TextPlacementRefusal.MARKDOWN_POSITION.name()).toSet() ==
                    TextPlacementRefusal.values()*.name().toSet()
            TemplateLimit.values()*.name().toSet() == (TextLimit.values()*.name().toSet() -
                    [TextLimit.MARKDOWN_STRUCTURE.name(), TextLimit.NODE_LIMIT.name(), TextLimit.EXPANSION.name()].toSet())
        }
    }

    def 'overlong sources are refused before the same early syntax error at every text entry'() {
        given:
        def source = '{{}}' + 'x' * (TemplateParser.MAXIMUM_SOURCE_CHARACTERS - 3)
        def bound = template(source)
        def request = main(source, output).build()

        expect:
        verifyAll {
            TextTemplates.inspect(source) == new TextInspection.Limited(TextLimit.TEMPLATE_CHARACTERS)
            TextTemplates.inspect(bound, output) == new TextInspection.Limited(TextLimit.TEMPLATE_CHARACTERS)
            TextTemplates.fill(source, TemplateValues.builder().build(), LIMITS) == new TextFill.Limited(TextLimit.TEMPLATE_CHARACTERS)
            TextTemplates.prepareFill(bound, TemplateValues.builder().build(), LIMITS, output) == new TextPreparation.Refused(new TextFill.Limited(TextLimit.TEMPLATE_CHARACTERS))
            TextTemplates.prepare(request) == new TextPreparation.Refused(new TextFill.Limited(TextLimit.TEMPLATE_CHARACTERS))
        }

        where:
        output << TextOutputKind.values()
    }

    def 'the source and marker ceilings accept the last valid input and identify the first overflowing counter'() {
        given:
        def marker = '{{v}}'
        def source = measureMarkers ? marker * (TemplateParser.MAXIMUM_MARKERS + extra) :
                'x' * (TemplateParser.MAXIMUM_SOURCE_CHARACTERS + extra)

        when:
        def result = TextTemplates.inspect(source)

        then:
        if (extra == 0) {
            result instanceof TextInspection.Declared
            result.fields()*.name() == (measureMarkers ? ['v'] : [])
        } else {
            result == new TextInspection.Limited(measureMarkers ? TextLimit.TEMPLATE_STRUCTURE : TextLimit.TEMPLATE_CHARACTERS)
        }

        where:
        [measureMarkers, extra] << [[false, true], [0, 1]].combinations()
    }

    def 'hidden entries preserve their indexes and emit only the hidden placeholder without a value use'() {
        given:
        def at = ValuePosition.ROOT.member('items')
        def tree = ValueTree.builder(new JsonObject([new JsonMember('items', new JsonArray([
                new JsonString('Cannot view'), JsonNull.NULL, new JsonString('last')]))]))
                .facts([new PositionFact.ScalarList(at, ScalarKind.ONE_LINE_TEXT),
                        new PositionFact.Scalar(at.index(0), ScalarKind.ONE_LINE_TEXT, Optional.empty()),
                        new PositionFact.Hidden(at.index(1)),
                        new PositionFact.Scalar(at.index(2), ScalarKind.ONE_LINE_TEXT, Optional.empty())]).build()
        def request = main('{{items[]}}', TextOutputKind.PLAIN_TEXT).tree(tree).hiddenText(HIDDEN).build()

        when:
        def prepared = TextTemplates.prepare(request).prepared()

        then:
        verifyAll {
            prepared.fill() == new TextFill.Filled('Cannot view\nCannot view\nlast')
            prepared.consumption().uses() == [new ValueConsumption.Use(at, ValueUse.REPEAT_COUNT),
                    new ValueConsumption.Use(at.index(0), ValueUse.INSERTED), new ValueConsumption.Use(at.index(2), ValueUse.INSERTED)]
        }
    }
}
