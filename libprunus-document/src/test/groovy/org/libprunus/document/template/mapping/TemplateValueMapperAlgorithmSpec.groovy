package org.libprunus.document.template.mapping

import static org.libprunus.document.template.TemplateValueMismatch.*

import org.libprunus.document.rendering.RenderIntent
import org.libprunus.document.rendering.ScalarKind
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.TemplateField
import org.libprunus.document.template.syntax.TemplateValueMatching
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.json.*
import spock.lang.Specification

class TemplateValueMapperAlgorithmSpec extends Specification {
    private static final ValuePosition ROOT = ValuePosition.ROOT
    private static final ValuePosition VALUE = ROOT.member('value')
    private static final TemplateField.Text TEXT = new TemplateField.Text('value')
    private static final TemplateField.ScalarList LIST = new TemplateField.ScalarList('value')

    def 'a null or container value with a matching scalar fact and intent reports its own shape and consumes both'() {
        given:
        def tree = ValueTree.builder(object(input)).facts([scalar(VALUE)]).intents(intents).build()

        when:
        def result = TemplateValueMapper.map(tree, [TEXT])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Rejected
            it.mismatch() == TemplateValueMatching.Mismatch.at(reason, VALUE)
        }

        where:
        [input, intents] << [[JsonNull.NULL, new JsonObject([]), new JsonArray([])],
                             [[], [new PositionIntent(VALUE, RenderIntent.TEXT)]]].combinations()
        reason = input instanceof JsonNull ? NULL_VALUE : WRONG_KIND
    }

    def 'a declaration of another kind, a repeated one or a foreign one is still the first refusal ahead of the shape'() {
        given:
        def tree = ValueTree.builder(object(JsonNull.NULL)).facts(facts).build()

        when:
        def result = TemplateValueMapper.map(tree, [TEXT])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Rejected
            it.mismatch() == TemplateValueMatching.Mismatch.at(INVALID_POSITION_FACT, position)
        }

        where:
        facts                                                           || position
        [new PositionFact.ScalarList(VALUE, ScalarKind.ONE_LINE_TEXT)]  || VALUE
        [scalar(VALUE), scalar(VALUE)]                                  || VALUE
        [scalar(VALUE), scalar(ROOT.member('foreign'))]                 || ROOT.member('foreign')
    }

    def 'a non-array value for a list with a matching list fact and intent reports the wrong kind and consumes both'() {
        given:
        def tree = ValueTree.builder(object(new JsonString('entry')))
                .facts(facts).intents(intents).build()

        when:
        def result = TemplateValueMapper.map(tree, [LIST])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Rejected
            it.mismatch() == TemplateValueMatching.Mismatch.at(reason, VALUE)
        }

        where:
        facts                                                              | intents                                          || reason
        []                                                                 | []                                               || WRONG_KIND
        [new PositionFact.ScalarList(VALUE, ScalarKind.MULTI_LINE_TEXT)]   | []                                               || WRONG_KIND
        [new PositionFact.ScalarList(VALUE, ScalarKind.MULTI_LINE_TEXT)]   | [new PositionIntent(VALUE, RenderIntent.TEXT)]   || WRONG_KIND
        [scalar(VALUE)]                                                    | []                                               || INVALID_POSITION_FACT
    }

    def 'a null list item reports its null only when its fact has the kind the list declares'() {
        given:
        def tree = ValueTree.builder(object(new JsonArray([JsonNull.NULL])))
                .facts([new PositionFact.ScalarList(VALUE, ScalarKind.NUMBER),
                        new PositionFact.Scalar(VALUE.index(0), itemKind, Optional.empty())]).build()

        when:
        def result = TemplateValueMapper.map(tree, [LIST])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Rejected
            it.mismatch() == TemplateValueMatching.Mismatch.at(reason, VALUE.index(0))
        }

        where:
        itemKind                   || reason
        ScalarKind.NUMBER          || NULL_VALUE
        ScalarKind.MULTI_LINE_TEXT || INVALID_POSITION_FACT
    }

    def 'the entry count accepts the last entry and names the first excess entry'() {
        given:
        def root = object(new JsonArray([JsonNull.NULL, JsonNull.NULL, JsonNull.NULL]))
        def tree = ValueTree.builder(root).limits(MappingLimits.builder().maximumMembersAndItems(entries).build()).build()

        when:
        def result = TemplateValueMapper.map(tree, [new TemplateField.Part('value', [])])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Rejected
            it.mismatch() == TemplateValueMatching.Mismatch.at(reason, position)
        }

        where:
        entries || reason           | position
        4       || NULL_VALUE       | VALUE.index(0)
        3       || STRUCTURAL_LIMIT | VALUE.index(2)
    }

    def 'the depth and name ceilings accept the last position and name the first position past them'() {
        given:
        def root = object(new JsonArray([JsonNull.NULL]))
        def tree = ValueTree.builder(root).limits(limits).build()

        when:
        def result = TemplateValueMapper.map(tree, [new TemplateField.Part('value', [])])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Rejected
            it.mismatch() == TemplateValueMatching.Mismatch.at(reason, position)
        }

        where:
        limits                                                     || reason           | position
        MappingLimits.builder().maximumDepth(2).build()            || NULL_VALUE       | VALUE.index(0)
        MappingLimits.builder().maximumDepth(1).build()            || STRUCTURAL_LIMIT | VALUE.index(0)
        MappingLimits.builder().maximumNameCharacters(5).build()   || NULL_VALUE       | VALUE.index(0)
        MappingLimits.builder().maximumNameCharacters(4).build()   || STRUCTURAL_LIMIT | VALUE
    }

    def 'repeated mapping of the same tree gives the same refusal at the same position'() {
        given:
        def tree = ValueTree.builder(object(JsonNull.NULL)).facts([scalar(VALUE)]).build()

        when:
        def first = TemplateValueMapper.map(tree, [TEXT])
        def second = TemplateValueMapper.map(tree, [TEXT])

        then:
        verifyAll {
            first instanceof TemplateValueMapping.Rejected
            first == second
            first.mismatch() == TemplateValueMatching.Mismatch.at(NULL_VALUE, VALUE)
        }
    }

    private static JsonObject object(JsonValue value) {
        new JsonObject([new JsonMember('value', value)])
    }

    private static PositionFact.Scalar scalar(ValuePosition position) {
        new PositionFact.Scalar(position, ScalarKind.MULTI_LINE_TEXT, Optional.empty())
    }
}
