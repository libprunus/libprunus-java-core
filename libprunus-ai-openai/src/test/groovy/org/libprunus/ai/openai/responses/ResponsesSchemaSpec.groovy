package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.BUDGET
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json

import org.libprunus.ai.catalog.SchemaFeature
import org.libprunus.ai.schema.Strictness
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonObject
import spock.lang.Specification
import spock.lang.Timeout

class ResponsesSchemaSpec extends Specification {
    private static final Set<SchemaFeature> FEATURES = EnumSet.allOf(SchemaFeature)
    private static final int LIVENESS_SECONDS = 30

    def 'a closed nested object is admitted when all of its constraints are registered'() {
        given:
        def schema = json(closed([
            tags: [type: 'array', items: [type: 'string', enum: ['red', 'blue'], title: 'Tag']],
            detail: closed([count: [type: 'integer', const: 2], enabled: [type: 'boolean'], note: [type: 'null']])
        ]))

        when:
        def support = ResponsesSchema.check(schema, Strictness.STRICT, BUDGET, FEATURES)

        then:
        support == ResponsesSchema.Support.SUPPORTED
    }

    def 'the route refuses a schema whose constraint is present but unavailable'() {
        given:
        def schema = json(declaration)
        def supported = EnumSet.copyOf(FEATURES)
        supported.remove(feature)

        when:
        def support = ResponsesSchema.check(schema, Strictness.RELAXED, BUDGET, supported)

        then:
        support == ResponsesSchema.Support.UNSUPPORTED

        where:
        declaration                                                           || feature
        [type: 'object']                                                      || SchemaFeature.OBJECT
        closed([tag: [type: 'string']])                                       || SchemaFeature.REQUIRED
        [type: 'object', additionalProperties: false]                         || SchemaFeature.CLOSED_PROPERTIES
        closed([tag: [type: 'array', items: [type: 'string']]])                 || SchemaFeature.ITEMS
        closed([tag: [type: 'string', enum: ['red']]])                          || SchemaFeature.ENUM
        closed([tag: [type: 'string', const: 'red']])                           || SchemaFeature.CONST
    }

    def 'the route refuses a malformed or open strict schema before it can govern an answer'() {
        given:
        def schema = json(declaration)

        when:
        def support = ResponsesSchema.check(schema, Strictness.STRICT, BUDGET, FEATURES)

        then:
        support == ResponsesSchema.Support.UNSUPPORTED

        where:
        declaration << [
            'object', [type: 'string'], [type: 'unknown'], [:], [type: 1],
            [type: 'object', properties: []], [type: 'object', properties: [tag: null]],
            [type: 'object', required: 'tag'], [type: 'object', required: [2]],
            [type: 'object', required: ['missing']],
            closed([tag: [type: 'string']]) + [required: ['tag', 'tag']],
            closed([tag: [type: 'string']]) + [required: []],
            closed([:]) + [additionalProperties: true],
            [type: 'object'],
            closed([tag: [type: 'array']]),
            closed([tag: [type: 'array', items: true]]),
            closed([tag: [type: 'string', items: [type: 'string']]]),
            closed([tag: [type: 'string', properties: [:]]]),
            closed([tag: [type: 'string', enum: []]]),
            closed([tag: [type: 'string', enum: 'red']]),
            closed([tag: [type: 'string', enum: [1]]]),
            closed([tag: [type: 'string', const: true]]),
            closed([tag: [type: 'array', items: [type: 'string'], const: []]]),
            closed([tag: [type: 'object', const: [:]]]),
            closed([tag: [type: 'string', description: false]]),
            closed([tag: [type: 'string', format: 'invented']])
        ]
    }

    def 'a schema whose text exceeds the bound is too large, not unsupported'() {
        given:
        def schema = json(closed([tag: [type: 'string', description: 'x' * (BUDGET + 1)]]))

        when:
        def support = ResponsesSchema.check(schema, Strictness.RELAXED, BUDGET, FEATURES)

        then:
        support == ResponsesSchema.Support.TOO_LARGE
    }

    def 'duplicate schema members are refused at the JSON tree boundary'() {
        given:
        def schema = new JsonObject([new JsonMember('type', json('object')), new JsonMember('type', json('string'))])

        when:
        def support = ResponsesSchema.check(schema, Strictness.RELAXED, BUDGET, FEATURES)

        then:
        support == ResponsesSchema.Support.UNSUPPORTED
    }

    def 'a supported schema accepts a matching payload and rejects violations of its declared constraints'() {
        given:
        def schema = json(declaration)
        assert ResponsesSchema.check(schema, strictness, BUDGET, FEATURES) == ResponsesSchema.Support.SUPPORTED

        when:
        def accepted = ResponsesSchema.accepts(schema, json(payload))

        then:
        accepted == permitted

        where:
        declaration                                                     | strictness         | payload                       || permitted
        closed([count: [type: 'integer', const: 2]])                     | Strictness.STRICT  | [count: 2.00]                 || true
        closed([count: [type: 'integer', const: 2]])                     | Strictness.STRICT  | [count: 3]                    || false
        closed([count: [type: 'integer']])                              | Strictness.STRICT  | [count: 2.5]                  || false
        closed([count: [type: 'integer']])                              | Strictness.STRICT  | [count: '2']                  || false
        closed([tag: [type: 'string', const: 'red']])                    | Strictness.STRICT  | [tag: 'blue']                 || false
        closed([tag: [type: 'string', enum: ['red', 'blue']]])           | Strictness.STRICT  | [tag: 'blue']                 || true
        closed([tag: [type: 'string', enum: ['red', 'blue']]])           | Strictness.STRICT  | [tag: 'green']                || false
        closed([tags: [type: 'array', items: [type: 'string']]])         | Strictness.STRICT  | [tags: ['red', 'blue']]       || true
        closed([tags: [type: 'array', items: [type: 'string']]])         | Strictness.STRICT  | [tags: ['red', 1]]            || false
        closed([tags: [type: 'array', items: [type: 'string']]])         | Strictness.STRICT  | [tags: 'red']                 || false
        closed([tag: [type: 'string']])                                 | Strictness.STRICT  | [other: 'red']               || false
        closed([tag: [type: 'string']])                                 | Strictness.STRICT  | [tag: 'red', other: 'blue']   || false
        [type: 'object', properties: [tag: [type: 'string']]]           | Strictness.RELAXED | [other: 'red']               || true
        closed([enabled: [type: 'boolean']])                            | Strictness.STRICT  | [enabled: false]             || true
        closed([enabled: [type: 'boolean']])                            | Strictness.STRICT  | [enabled: 'false']           || false
        closed([detail: [type: 'null']])                                | Strictness.STRICT  | [detail: null]               || true
        closed([detail: [type: 'null']])                                | Strictness.STRICT  | [detail: false]              || false
        closed([score: [type: 'number', enum: [1, 2]]])                  | Strictness.STRICT  | [score: 2.00]                || true
        closed([score: [type: 'number', enum: [1, 2]]])                  | Strictness.STRICT  | [score: 2.01]                || false
        closed([score: [type: 'number']])                               | Strictness.STRICT  | [score: '2']                 || false
        closed([:])                                                     | Strictness.STRICT  | []                           || false
        [type: 'object']                                                | Strictness.RELAXED | [other: 'red']               || true
        [type: 'object', required: []]                                  | Strictness.RELAXED | [other: 'red']               || true
    }

    def 'a wide object is judged by member name wherever the offending member sits'() {
        given:
        def names = (0..<2000).collect { 'property' + it }
        def schema = json(closed(names.collectEntries { [it, [type: 'integer']] }))
        def payload = json(names.findAll { it != omitted }.collectEntries { [it, 1] })

        when:
        def accepted = ResponsesSchema.accepts(schema, payload)

        then:
        accepted == permitted

        where:
        omitted        || permitted
        null           || true
        'property0'    || false
        'property1999' || false
    }

    def 'a repeated member name is validated at every occurrence and satisfies a required name once'() {
        given:
        def schema = json(closed([tag: [type: 'string']]))
        def payload = new JsonObject(values.collect { new JsonMember('tag', json(it)) })

        when:
        def accepted = ResponsesSchema.accepts(schema, payload)

        then:
        accepted == permitted

        where:
        values     || permitted
        ['a', 'b'] || true
        ['a', 1]   || false
        [1, 'a']   || false
    }

    def 'a required name is looked up in its own object scope, never in an enclosing or nested one'() {
        given:
        def schema = json(closed([outer: closed([tag: [type: 'string']]), tag: [type: 'string']]))

        when:
        def accepted = ResponsesSchema.accepts(schema, json(payload))

        then:
        accepted == permitted

        where:
        payload                                  || permitted
        [outer: [tag: 'a'], tag: 'b']             || true
        [outer: [:], tag: 'b']                   || false
        [outer: [tag: 'a']]                      || false
    }

    @Timeout(LIVENESS_SECONDS)
    def 'a very wide object is judged within the liveness bound in both directions'() {
        given:
        def names = (0..<20000).collect { 'property' + it }
        def schema = json(closed(names.collectEntries { [it, [type: 'integer']] }))
        def complete = json(names.collectEntries { [it, 1] })
        def extra = json(names.collectEntries { [it, 1] } + [unknown: 1])

        expect:
        ResponsesSchema.accepts(schema, complete)
        !ResponsesSchema.accepts(schema, extra)
    }

    private static Map closed(Map properties) {
        [type: 'object', properties: properties, required: properties.keySet().toList(), additionalProperties: false]
    }
}
