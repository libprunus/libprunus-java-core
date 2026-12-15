package org.libprunus.document.template.mapping

import org.libprunus.document.rendering.RenderIntent
import org.libprunus.document.rendering.ScalarKind
import org.libprunus.document.template.TemplateValue
import org.libprunus.document.template.TemplateValueMismatch
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.TemplateField
import org.libprunus.document.template.syntax.TemplateValueMatching
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.json.*
import spock.lang.Specification

class TemplateValueMapperSpec extends Specification {
    private static final ValuePosition ROOT = ValuePosition.ROOT
    private static final ValuePosition VALUE = ROOT.member('value')
    private static final TemplateField.Text FIELD = new TemplateField.Text('value')

    def 'a scalar keeps its original lexical spelling and has no governing intent by default'() {
        given:
        def tree = ValueTree.builder(new JsonObject([new JsonMember('value', input)]))
                .facts([new PositionFact.Scalar(VALUE, kind, Optional.ofNullable(lexical))]).build()

        when:
        def result = TemplateValueMapper.map(tree, [FIELD])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Mapped
            it.values().value('value') == expected
            it.governingIntent(VALUE).empty
        }

        where:
        input                               | kind                       | lexical                  || expected
        new JsonNumber('1000')              | ScalarKind.NUMBER          | null                     || new TemplateValue.Text('1000')
        new JsonNumber('1e3')               | ScalarKind.NUMBER          | null                     || new TemplateValue.Text('1e3')
        new JsonNumber('1000.0')            | ScalarKind.NUMBER          | null                     || new TemplateValue.Text('1000.0')
        JsonBoolean.FALSE                   | ScalarKind.BOOLEAN         | null                     || new TemplateValue.Text('false')
        new JsonString('a\r\nb\rc')         | ScalarKind.ONE_LINE_TEXT   | null                     || new TemplateValue.Text('a\nb\nc')
        new JsonString('**a**')             | ScalarKind.MULTI_LINE_TEXT | null                     || new TemplateValue.Markdown('**a**')
        new JsonString('2040-01-03')        | ScalarKind.DATE            | '2040-01-03'             || new TemplateValue.Text('2040-01-03')
        new JsonString('2040-01-03T01:02Z') | ScalarKind.INSTANT         | '2040-01-03T01:02Z'      || new TemplateValue.Text('2040-01-03T01:02Z')
        new JsonString('measured')          | ScalarKind.SCALAR_TEXT     | 'measured'               || new TemplateValue.Text('measured')
    }

    def 'a missing or contradictory fact rejects the original member position with no mapped values'() {
        given:
        def tree = ValueTree.builder(new JsonObject([new JsonMember('value', new JsonString('value'))]))
                .facts(facts).build()

        when:
        def result = TemplateValueMapper.map(tree, [FIELD])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Rejected
            it.mismatch().reason() == TemplateValueMismatch.INVALID_POSITION_FACT
            it.mismatch().position().get() == VALUE
        }

        where:
        facts << [[], [new PositionFact.Scalar(VALUE, ScalarKind.NUMBER, Optional.empty())],
                  [new PositionFact.Scalar(VALUE, ScalarKind.DATE, Optional.of('different'))],
                  [new PositionFact.Scalar(VALUE, ScalarKind.INSTANT, Optional.empty())],
                  [new PositionFact.Scalar(VALUE, ScalarKind.ONE_LINE_TEXT, Optional.of('value'))],
                  [new PositionFact.Hidden(VALUE), new PositionFact.Hidden(VALUE)]]
    }

    def 'a hard limit after a duplicate wins at its own position and a larger budget exposes the duplicate'() {
        given:
        def root = new JsonObject([new JsonMember('value', JsonNull.NULL), new JsonMember('value', JsonNull.NULL),
                                  new JsonMember('tail', new JsonArray([JsonNull.NULL]))])
        def tree = ValueTree.builder(root).limits(MappingLimits.builder().maximumNodes(nodes).build()).build()

        when:
        def result = TemplateValueMapper.map(tree, [FIELD])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Rejected
            it.mismatch().reason() == reason
            it.mismatch().position().get() == position
        }

        where:
        nodes || reason                                 | position
        4     || TemplateValueMismatch.STRUCTURAL_LIMIT | ROOT.member('tail').index(0)
        5     || TemplateValueMismatch.DUPLICATE_MEMBER | VALUE
    }

    def 'an explicit null has its own refusal and a missing member wins over extra or wrong shape'() {
        given:
        def tree = ValueTree.builder(new JsonObject(members)).build()

        when:
        def result = TemplateValueMapper.map(tree, [FIELD])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Rejected
            it.mismatch().reason() == expected
            it.mismatch().position().get() == position
        }

        where:
        members                                                             || expected                                | position
        [new JsonMember('value', JsonNull.NULL)]                             || TemplateValueMismatch.NULL_VALUE        | VALUE
        [new JsonMember('extra', JsonNull.NULL)]                             || TemplateValueMismatch.MISSING_VALUE     | VALUE
        [new JsonMember('extra', JsonNull.NULL), new JsonMember('value', new JsonArray([]))] ||
                TemplateValueMismatch.UNDECLARED_VALUE | ROOT.member('extra')
    }

    def 'collection narrowing owns visible items at their original indexes and a hidden item owns no intent'() {
        given:
        def root = new JsonObject([new JsonMember('value', new JsonArray([JsonNull.NULL, new JsonString('**seen**')]))])
        def tree = ValueTree.builder(root).facts([new PositionFact.ScalarList(VALUE, ScalarKind.MULTI_LINE_TEXT),
                new PositionFact.Hidden(VALUE.index(0)),
                new PositionFact.Scalar(VALUE.index(1), ScalarKind.MULTI_LINE_TEXT, Optional.empty())])
                .intents([new PositionIntent(VALUE, RenderIntent.TEXT), new PositionIntent(VALUE.index(1), RenderIntent.TEXT)]).build()

        when:
        def result = TemplateValueMapper.map(tree, [new TemplateField.ScalarList('value')])

        then:
        verifyAll(result) {
            it instanceof TemplateValueMapping.Mapped
            it.values().value('value').items() == [new TemplateValue.Scalar.Hidden(), new TemplateValue.Text('**seen**')]
            it.governingIntent(VALUE.index(1)) == Optional.of(VALUE)
            it.governingIntent(VALUE.index(0)).empty
        }
    }

    def 'layout selection checks addresses in omitted subtrees against the original projection'() {
        given:
        def root = new JsonObject([new JsonMember('value', new JsonString('shown')),
                                  new JsonMember('omitted', new JsonObject([new JsonMember('child', new JsonString('unused'))]))])
        def tree = ValueTree.builder(root).facts([new PositionFact.Scalar(VALUE, ScalarKind.ONE_LINE_TEXT, Optional.empty()),
                new PositionFact.Scalar(ROOT.member('omitted').member(member), ScalarKind.ONE_LINE_TEXT, Optional.empty())]).build()

        when:
        def result = TemplateValueMapper.layout(tree, [FIELD])

        then:
        if (accepted) {
            verifyAll(result) {
                it instanceof TemplateValueMapping.Mapped
                it.values().value('value') == new TemplateValue.Text('shown')
                TemplateValueMatching.mismatch(it.values(), [FIELD]).empty
            }
        } else {
            verifyAll(result) {
                it instanceof TemplateValueMapping.Rejected
                it.mismatch().reason() == TemplateValueMismatch.INVALID_POSITION_FACT
                it.mismatch().position().get() == ROOT.member('omitted').member(member)
            }
        }

        where:
        member    || accepted
        'child'   || true
        'outside' || false
    }

    def 'repeat mapping preserves selected row order, hides whole rows and excludes omitted fields'() {
        given:
        def first = VALUE.index(0).member('caption')
        def hidden = VALUE.index(1)
        def lastRow = VALUE.index(2)
        def last = lastRow.member('caption')
        def notices = lastRow.member('notices')
        def root = object('value', new JsonArray([
            object('caption', new JsonString('**first**')),
            JsonNull.NULL,
            new JsonObject([new JsonMember('caption', new JsonString('**last**')),
                new JsonMember('notices', new JsonArray([new JsonString('omitted')]))])
        ]))
        def tree = ValueTree.builder(root).facts([scalar(first), new PositionFact.Hidden(hidden), scalar(last),
            scalar(notices.index(0))]).intents([new PositionIntent(first, RenderIntent.TEXT),
            new PositionIntent(notices.index(0), RenderIntent.TEXT)]).build()
        def field = new TemplateField.Part('value', [new TemplateField.Text('caption')])

        when:
        def result = TemplateValueMapper.layout(tree, [field])

        then:
        def rows = result.values().value('value').items()
        verifyAll {
            result instanceof TemplateValueMapping.Mapped
            rows*.rowState() == [TemplateValues.RowState.VISIBLE, TemplateValues.RowState.HIDDEN, TemplateValues.RowState.VISIBLE]
            rows.first().value('caption') == new TemplateValue.Text('**first**')
            rows.last().value('caption') == new TemplateValue.Markdown('**last**')
            TemplateValueMatching.mismatch(result.values(), [field]).isEmpty()
            result.governingIntent(first) == Optional.of(first)
            result.governingIntent(last).isEmpty()
            result.governingIntent(notices.index(0)).isEmpty()
        }
    }

    def 'a hidden value fulfills the selected declaration without exposing its original shape'() {
        given:
        def tree = ValueTree.builder(object('value', JsonNull.NULL)).facts([new PositionFact.Hidden(VALUE)]).build()

        when:
        def result = TemplateValueMapper.map(tree, [field])

        then:
        verifyAll {
            result instanceof TemplateValueMapping.Mapped
            result.values().value('value') == new TemplateValue.Scalar.Hidden()
            result.governingIntent(VALUE).isEmpty()
        }

        where:
        field << [FIELD, new TemplateField.ScalarList('value'), new TemplateField.Part('value', [new TemplateField.Text('caption')])]
    }

    def 'invalid input #input does not return any mapped values and identifies the first rejected position'() {
        given:
        def tree = ValueTree.builder(input).facts(facts).intents(intents).build()

        when:
        def result = TemplateValueMapper.map(tree, [field])

        then:
        verifyAll {
            result instanceof TemplateValueMapping.Rejected
            result.mismatch() == TemplateValueMatching.Mismatch.at(reason, position)
        }

        where:
        input                                      | field                                  | facts                                                    | intents || reason | position
        new JsonArray([])                          | FIELD                                  | []                                                       | []      || TemplateValueMismatch.WRONG_KIND | ROOT
        object('value', new JsonObject([]))         | FIELD                                  | []                                                       | []      || TemplateValueMismatch.WRONG_KIND | VALUE
        object('value', new JsonString('entry'))    | new TemplateField.Part('value', [])    | []                                                       | []      || TemplateValueMismatch.WRONG_KIND | VALUE
        object('value', new JsonArray([JsonNull.NULL])) | new TemplateField.Part('value', []) | []                                                       | []      || TemplateValueMismatch.NULL_VALUE | VALUE.index(0)
        object('value', new JsonString('entry'))    | new TemplateField.ScalarList('value') | []                                                       | []      || TemplateValueMismatch.WRONG_KIND | VALUE
        object('value', new JsonArray([]))          | new TemplateField.ScalarList('value') | []                                                       | []      || TemplateValueMismatch.INVALID_POSITION_FACT | VALUE
        object('value', new JsonArray([new JsonString('entry')])) | new TemplateField.ScalarList('value') | [new PositionFact.ScalarList(VALUE, ScalarKind.NUMBER), scalar(VALUE.index(0))] | [] || TemplateValueMismatch.INVALID_POSITION_FACT | VALUE.index(0)
        object('value', new JsonArray([]))          | new TemplateField.ScalarList('value') | [new PositionFact.ScalarList(VALUE, ScalarKind.NUMBER)]   | [new PositionIntent(VALUE, RenderIntent.MARKDOWN)] || TemplateValueMismatch.INVALID_INTENT | VALUE
        object('value', new JsonArray([new JsonString('entry')])) | new TemplateField.ScalarList('value') | [new PositionFact.ScalarList(VALUE, ScalarKind.MULTI_LINE_TEXT), scalar(VALUE.index(0))] | [new PositionIntent(VALUE, RenderIntent.TEXT), new PositionIntent(VALUE.index(0), RenderIntent.MARKDOWN)] || TemplateValueMismatch.INVALID_INTENT | VALUE.index(0)
        object('value', JsonBoolean.TRUE)           | FIELD                                  | [new PositionFact.Scalar(VALUE, ScalarKind.BOOLEAN, Optional.empty())] | [new PositionIntent(VALUE, RenderIntent.MARKDOWN)] || TemplateValueMismatch.INVALID_INTENT | VALUE
        object('value', new JsonString('entry'))    | FIELD                                  | [scalar(VALUE)]                                          | [new PositionIntent(VALUE, RenderIntent.TEXT), new PositionIntent(VALUE, RenderIntent.TEXT)] || TemplateValueMismatch.INVALID_INTENT | VALUE
        object('value', new JsonString('entry'))    | FIELD                                  | [scalar(VALUE)]                                          | [new PositionIntent(ROOT.member('outside'), RenderIntent.TEXT)] || TemplateValueMismatch.INVALID_INTENT | ROOT.member('outside')
    }

    def 'a #limit limit returns the first over-budget position and no partial values'() {
        given:
        def tree = ValueTree.builder(new JsonObject([new JsonMember('value', new JsonString('entry')),
            new JsonMember('caption', new JsonString('notice'))])).facts([scalar(VALUE), scalar(ROOT.member('caption'))])
            .intents([new PositionIntent(VALUE, RenderIntent.TEXT)]).limits(limits).build()

        when:
        def result = TemplateValueMapper.map(tree, [FIELD, new TemplateField.Text('caption')])

        then:
        verifyAll {
            result instanceof TemplateValueMapping.Rejected
            result.mismatch() == TemplateValueMatching.Mismatch.at(reason, position)
        }

        where:
        limit        | limits                                                 || reason | position
        'depth'      | MappingLimits.builder().maximumDepth(0).build()        || TemplateValueMismatch.STRUCTURAL_LIMIT | VALUE
        'entry'      | MappingLimits.builder().maximumMembersAndItems(1).build() || TemplateValueMismatch.STRUCTURAL_LIMIT | ROOT.member('caption')
        'name'       | MappingLimits.builder().maximumNameCharacters(5).build() || TemplateValueMismatch.STRUCTURAL_LIMIT | ROOT.member('caption')
        'fact'       | MappingLimits.builder().maximumFacts(1).build()          || TemplateValueMismatch.STRUCTURAL_LIMIT | ROOT.member('caption')
        'intent'     | MappingLimits.builder().maximumIntents(0).build()        || TemplateValueMismatch.STRUCTURAL_LIMIT | VALUE
        'fact path'  | MappingLimits.builder().maximumPositionComponents(1).build() || TemplateValueMismatch.STRUCTURAL_LIMIT | ROOT.member('caption')
        'intent path' | MappingLimits.builder().maximumPositionComponents(2).build() || TemplateValueMismatch.STRUCTURAL_LIMIT | VALUE
        'single'     | MappingLimits.builder().maximumSingleValueCharacters(4).build() || TemplateValueMismatch.VALUE_TOO_LONG | VALUE
        'cumulative' | MappingLimits.builder().maximumTotalCharacters(10).build() || TemplateValueMismatch.VALUE_TOO_LONG | ROOT.member('caption')
    }

    private static JsonObject object(String key, JsonValue value) { new JsonObject([new JsonMember(key, value)]) }

    private static PositionFact.Scalar scalar(ValuePosition position) {
        new PositionFact.Scalar(position, ScalarKind.MULTI_LINE_TEXT, Optional.empty())
    }
}
