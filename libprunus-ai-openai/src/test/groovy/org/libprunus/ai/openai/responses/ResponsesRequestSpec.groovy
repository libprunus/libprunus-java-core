package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonSlurper
import org.libprunus.ai.cache.CacheBlockBytes
import org.libprunus.ai.catalog.CacheReuseControl
import org.libprunus.ai.catalog.CacheUse
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.ToolCount
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.reasoning.ReasoningEffort
import org.libprunus.ai.request.*
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.search.DomainName
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.ai.wire.HttpMethod
import org.libprunus.json.JsonString
import spock.lang.Specification

class ResponsesRequestSpec extends Specification {
    private static final NamedValue BINDING = new NamedValue('entry', new JsonString('Café'))
    private static final String BINDING_TEXT = '{"name":"entry","value":"Café"}'
    def "freezes the flat function independently of the search selection and answer strictness"() {
        given:
        def function = tool(strictness: Strictness.RELAXED)
        def offer = new ToolOffer.Offered([function], ToolSelectionMode.SINGLE)
        def format = new AnswerFormat.JsonSchema(function.inputSchema(), Strictness.STRICT)

        when:
        def request = prepare(offer: offer, search: search, format: format,
            delivery: Delivery.STREAM).request()
        def body = new JsonSlurper().parse(request.body().toArray())

        then:
        verifyAll {
            request.path() == '/v1/responses'
            request.method() == HttpMethod.POST
            body.store == false
            body.stream == true
            body.truncation == 'disabled'
            !body.containsKey('context_management')
            body.max_output_tokens == 48
            body.input*.role == ['developer', 'user']
            body.input.last().content == [[type: 'input_text', text: '{}']]
            body.text.format.strict == true
            body.tools.first() == [type: 'function', name: 'lookup', strict: false,
                description: 'Find a record\n{"openWorldHint":false,"readOnlyHint":true}', parameters: body.text.format.schema]
            body.tools.drop(1) == searchTools
            body.containsKey('include')
            body.include == (searchTools.empty ? ['reasoning.encrypted_content'] :
                ['web_search_call.action.sources', 'reasoning.encrypted_content'])
            body.containsKey('tool_choice') == (choice != null)
            body.tool_choice == choice
        }

        where:
        search                                                                                              || searchTools                                                                                   | choice
        new SearchRequest.Off()                                                                              || []                                                                                            | null
        new SearchRequest.OnDemand(SearchMode.OFFLINE, new SearchDomains.Named([new DomainName('example.org')])) || [[type:'web_search', external_web_access:false, filters:[allowed_domains:['example.org']]]] | null
        new SearchRequest.Forced(SearchMode.NETWORK, new SearchDomains.All())                                 || [[type:'web_search', external_web_access:true]]                                               | [type:'allowed_tools', mode:'required', tools:[[type:'web_search']]]
    }

    def "tool order leaves the frozen body identical while an independent change to strictness changes the function"() {
        given:
        def left = tool(name: 'alpha')
        def right = tool(name: 'omega')
        def body = { tools -> prepare(offer: new ToolOffer.Offered(tools, ToolSelectionMode.PARALLEL)).request().body() }

        when:
        def original = body([right, left])
        def reordered = body([left, right])
        def changed = body([tool(name: 'alpha', strictness: Strictness.RELAXED), right])

        then:
        verifyAll {
            original == reordered
            original != changed
            new JsonSlurper().parse(original.toArray()).tools*.name == ['alpha', 'omega']
        }
    }

    def "the production binding and cache tool block use the exact independent canonical bytes"() {
        given:
        def projection = new ResponsesBlockProjection(BUDGET)
        def function = tool()

        when:
        def binding = projection.projectBinding(new NamedValue('catalog', new JsonString('Café 🪁')), 4096).bytes()
        def block = projection.projectTool('actual_name', function)

        then:
        verifyAll {
            binding == bytes('{"name":"catalog","value":"Café 🪁"}')
            CacheBlockBytes.tool(block, BUDGET) == bytes('{"description":"Find a record\\n{\\"openWorldHint\\":false,\\"readOnlyHint\\":true}","name":"actual_name","schema":{"additionalProperties":false,"properties":{"tag":{"type":"string"}},"required":["tag"],"type":"object"},"strict":true}')
            block.hints().members().empty
        }
    }

    def "freezing succeeds at the exact encoded byte count and refuses one byte less"() {
        given:
        def turn = [new NamedValue('entry', new JsonString('🪁 "é"'))]
        def original = prepare(turn: turn).request().body()

        when:
        def exact = prepare(turn: turn, budget: original.size()).request().body()

        then:
        exact == original

        when:
        def refused = prepare(turn: turn, budget: original.size() - 1)

        then:
        tooLarge(refused)
    }

    def "the optimization key is written only when the call carries a route key and the route registers one on the base boundary"() {
        when:
        def body = new JsonSlurper().parse(prepare([cacheKey: keyed] + registered).request().body().toArray())

        then:
        verifyAll {
            body.containsKey('prompt_cache_key') == written
            !body.containsKey('prompt_cache_options')
        }

        where:
        keyed | registered                                                                                                                      || written
        false | [:]                                                                                                                             || false
        true  | [:]                                                                                                                             || true
        true  | [routeCaches:[cacheProfile(Set.of(), Set.of(CacheUse.REUSE))]]                                                                  || false
        true  | [routeCaches:[cacheProfile(Set.of(CacheReuseControl.OPTIMIZATION_KEY), Set.of(CacheUse.REUSE))]]                                 || true
        true  | [routeCaches:[cacheProfile(Set.of(CacheReuseControl.OPTIMIZATION_KEY), Set.of()), cacheProfile(Set.of(), Set.of(CacheUse.REUSE))]] || false
    }

    def 'only present version, run, shared and turn blocks occupy the registered request order'() {
        given:
        def run = new RunInstructions(bytes('Read the current heading.'))
        def options = context + [runInstructions: run, store: null]

        when:
        def body = new JsonSlurper().parse(prepare(options).request().body().toArray())

        then:
        verifyAll {
            body.input*.role == roles
            body.input.collect { it.content.first().text } == ['Use the catalog.'] + content
            !body.containsKey('store')
            !body.containsKey('stream')
        }

        where:
        context                                                            || roles                                      | content
        [versionContext: [BINDING]]                                        || ['developer', 'user', 'developer']         | [BINDING_TEXT, 'Read the current heading.']
        [shared: [BINDING]]                                                || ['developer', 'developer', 'user']         | ['Read the current heading.', BINDING_TEXT]
        [turn: [BINDING]]                                                  || ['developer', 'developer', 'user']         | ['Read the current heading.', BINDING_TEXT]
        [versionContext: [BINDING], shared: [BINDING], turn: [BINDING]]     || ['developer', 'user', 'developer', 'user', 'user'] | [BINDING_TEXT, 'Read the current heading.', BINDING_TEXT, BINDING_TEXT]
    }

    def 'the negotiated answer and reasoning shapes are encoded independently'() {
        given:
        def schema = tool().inputSchema()
        def format = answer.create(schema)
        def reasoning = new ReasoningRequest(Optional.of(ReasoningEffort.NONE), SummarySelection.REQUEST)

        when:
        def body = new JsonSlurper().parse(prepare([format: format, summaries: true, reasoning: reasoning]).request().body().toArray())

        then:
        verifyAll {
            body.text.format.type == answer.protocolType
            Optional.ofNullable(body.text.format.strict) == answer.strict
            body.reasoning == [effort: 'none', summary: 'auto']
            body.input*.role == (answer == AnswerShape.JSON_TEXT ? ['developer', 'developer', 'user'] : ['developer', 'user'])
            !body.containsKey('tool_choice')
        }

        where:
        answer << AnswerShape.values()
    }

    def 'a request that cannot fit its bound stops as too large and returns no frozen request'() {
        when:
        def prepared = prepare(budget: 12, turn: [BINDING])

        then:
        verifyAll {
            tooLarge(prepared)
            !(prepared instanceof ResponsesRequest.Prepared)
        }
    }

    def "a route the plan never registered or without a positive bound is refused"() {
        given:
        def registered = prepare().route()
        def unregistered = new OperationRoute(Operation.GENERATE, unregisteredDelivery, new ProcessingId('selected'))

        when:
        new ResponsesRequest.Route(registered.plan(), unregistered, maximum)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Unregistered Responses route'

        where:
        unregisteredDelivery | maximum
        Delivery.STREAM      | BUDGET
        Delivery.SINGLE      | 0
    }

    private static ResponsesRequest.Basis batchBasis(model, OperationRoute batch) {
        ResponsesRequest.Basis.forMembers(model, batch, new ResponsesBlockProjection(BUDGET), BUDGET)
    }

    def "a request using exactly what the route registers is frozen with the matching fields"() {
        when:
        def body = new JsonSlurper().parse(prepare(registered + options).request().body().toArray())

        then:
        body.subMap(expected.keySet()) == expected

        where:
        registered                                                                                   | options                                                                                           || expected
        [mayOmit:false]                                                                              | [reasoning:new ReasoningRequest(Optional.of(ReasoningEffort.NONE), SummarySelection.OMIT)]       || [reasoning:[effort:'none']]
        [strictness:Set.of(Strictness.RELAXED)]                                                      | [offer:new ToolOffer.Offered([tool(strictness:Strictness.RELAXED)], ToolSelectionMode.SINGLE)]   || [parallel_tool_calls:false]
        [tools:Set.of(ToolCount.PARALLEL)]                                                           | [offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL)]                              || [parallel_tool_calls:true]
    }

    def "a batch member is frozen without a stream flag"() {
        given:
        def batch = new OperationRoute(Operation.GENERATE, Delivery.BATCH, new ProcessingId('selected'))
        def model = registrationFor(batch).model()
        def basis = batchBasis(model, batch)

        when:
        def body = new JsonSlurper().parse(ResponsesRequest.member(basis, generation()).body().toArray())

        then:
        verifyAll {
            !body.containsKey('stream')
            body.max_output_tokens == 48
            body.truncation == 'disabled'
        }
    }

    def "a batch member offering a function tool is refused rather than frozen"() {
        given:
        def batch = new OperationRoute(Operation.GENERATE, Delivery.BATCH, new ProcessingId('selected'))
        def model = registrationFor(batch).model()
        def basis = batchBasis(model, batch)

        when:
        ResponsesRequest.member(basis, generation(offer: new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE)))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Batch members offer no tools'
    }

    private enum AnswerShape {
        JSON_TEXT('text', Optional.empty()),
        JSON_OBJECT('json_object', Optional.empty()),
        JSON_SCHEMA('json_schema', Optional.of(false))

        final String protocolType
        final Optional<Boolean> strict

        AnswerShape(String protocolType, Optional<Boolean> strict) { this.protocolType = protocolType; this.strict = strict }

        AnswerFormat create(org.libprunus.json.JsonValue schema) {
            switch (this) {
                case JSON_TEXT -> new AnswerFormat.JsonText(schema)
                case JSON_OBJECT -> new AnswerFormat.JsonObject()
                case JSON_SCHEMA -> new AnswerFormat.JsonSchema(schema, Strictness.RELAXED)
            }
        }
    }
}
