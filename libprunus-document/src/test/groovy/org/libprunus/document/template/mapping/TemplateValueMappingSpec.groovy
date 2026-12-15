package org.libprunus.document.template.mapping

import org.libprunus.document.rendering.RenderIntent
import org.libprunus.document.rendering.ScalarKind
import org.libprunus.document.template.TemplateValue
import org.libprunus.document.template.TemplateValueMismatch
import org.libprunus.document.template.syntax.TemplateField
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.json.*
import spock.lang.Specification

class TemplateValueMappingSpec extends Specification {
    private static final ValuePosition VALUE = ValuePosition.ROOT.member('value')

    def 'one declared text item with a failing sibling gives a refusal and no values at all'() {
        given:
        def root = new JsonObject([new JsonMember('value', new JsonString('kept')), new JsonMember('other', JsonNull.NULL)])
        def tree = ValueTree.builder(root).facts([text(VALUE)]).build()

        when:
        def result = TemplateValueMapper.map(tree, [new TemplateField.Text('value'), new TemplateField.Text('other')])

        then:
        verifyAll {
            result instanceof TemplateValueMapping.Rejected
            result.mismatch().reason() == TemplateValueMismatch.NULL_VALUE
            result.mismatch().position().get() == ValuePosition.ROOT.member('other')
        }
    }

    def 'list items keep their input order and a repeated mapping gives equal values'() {
        given:
        def items = new JsonArray([new JsonString('b'), new JsonString('a'), new JsonString('c')])
        def tree = ValueTree.builder(new JsonObject([new JsonMember('value', items)]))
                .facts([new PositionFact.ScalarList(VALUE, ScalarKind.ONE_LINE_TEXT)] +
                        (0..<3).collect { text(VALUE.index(it)) }).build()

        when:
        def first = TemplateValueMapper.map(tree, [new TemplateField.ScalarList('value')])
        def second = TemplateValueMapper.map(tree, [new TemplateField.ScalarList('value')])

        then:
        verifyAll {
            first instanceof TemplateValueMapping.Mapped
            first.values().value('value').items() == [new TemplateValue.Text('b'), new TemplateValue.Text('a'),
                                                        new TemplateValue.Text('c')]
            second.values().value('value') == first.values().value('value')
        }
    }

    def 'a governing intent is reported only for a multi-line item whose collection narrows it to text'() {
        given:
        def items = new JsonArray([new JsonString('**x**')])
        def tree = ValueTree.builder(new JsonObject([new JsonMember('value', items)]))
                .facts([new PositionFact.ScalarList(VALUE, ScalarKind.MULTI_LINE_TEXT),
                        new PositionFact.Scalar(VALUE.index(0), ScalarKind.MULTI_LINE_TEXT, Optional.empty())])
                .intents(intents).build()

        when:
        def result = TemplateValueMapper.map(tree, [new TemplateField.ScalarList('value')])

        then:
        verifyAll {
            result instanceof TemplateValueMapping.Mapped
            result.values().value('value').items() == [expected]
            result.governingIntent(VALUE.index(0)) == governing
        }

        where:
        intents                                        || expected                           | governing
        [new PositionIntent(VALUE, RenderIntent.TEXT)] || new TemplateValue.Text('**x**')    | Optional.of(VALUE)
        []                                             || new TemplateValue.Markdown('**x**') | Optional.empty()
    }

    private static PositionFact.Scalar text(ValuePosition position) {
        new PositionFact.Scalar(position, ScalarKind.ONE_LINE_TEXT, Optional.empty())
    }
}
