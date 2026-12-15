package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*
import static org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD

import groovy.json.JsonOutput
import java.time.Instant
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ProtocolId
import org.libprunus.ai.openai.responses.fixture.LocalResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.OutputProblem
import org.libprunus.ai.outcome.SearchAction
import org.libprunus.ai.outcome.TransportEvidence
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.protocol.TransportSubmission
import org.libprunus.ai.request.*
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import spock.lang.Specification

class ResponsesDecoderIntegrationSpec extends Specification {
    private static final String CREATED = event(0, 'response.created', [response:envelope(status:'in_progress', output:[])])
    private static final String COMPLETED = event(2, 'response.completed', [response:envelope()])
    private static final Map SEARCH_ITEM = [id:'search-item', type:'web_search_call', status:'completed',
        action:[type:'open_page', url:null]]

    def "the published Responses identity matches the identity on its compiled route"() {
        given:
        def provider = ResponsesProtocol.provider()

        when:
        def prepared = prepare()

        then:
        provider instanceof org.libprunus.ai.protocol.PublishedProtocolProvider
        provider.artifact() == prepared.route().plan().adapter()
    }

    def "a response cannot disclose an unsolicited reasoning summary or encrypted content"() {
        given:
        def prepared = prepare()
        def reasoning = [type: 'reasoning', id: 'reason', status: 'completed',
            encrypted_content: 'sealed', summary: [[type: 'summary_text', text: 'private summary']]]

        when:
        def completion = replay(prepared, JsonOutput.toJson(envelope(output: [reasoning, message()])))

        then:
        completion.evidence().reasoningSummary().empty
        completion instanceof CallOutcome.Answered
        !completion.toString().contains('sealed')
    }

    def "complete ordinary and framed streaming responses keep two search actions distinct from one billable request"() {
        given:
        def search = new SearchRequest.Forced(SearchMode.NETWORK, new SearchDomains.All())
        def prepared = prepare(offer: new ToolOffer.Offered([], ToolSelectionMode.SINGLE),
            search: search, delivery: delivery)
        def output = [
            [id:'first', type:'web_search_call', status:'completed', action:[type:'search', queries:['red', 'blue']]],
            [id:'second', type:'web_search_call', status:'completed', action:[type:'open_page', url:null]],
            message()
        ]
        def response = envelope(output: output, tool_usage: [web_search: [num_requests: 1]],
            usage: [input_tokens: 15, input_tokens_details: [cached_tokens: 3, cache_write_tokens: 2],
                    output_tokens: 7, output_tokens_details: [reasoning_tokens: 4]])
        def wire = delivery == Delivery.SINGLE ? JsonOutput.toJson(response) : event(4, 'response.completed', [response:response])

        when:
        def completion = replay(prepared, wire)

        then:
        verifyAll {
            completion.answer().value().text() == 'One record'
            completion.evidence().search()*.identity()*.item()*.text() == ['first', 'second']
            completion.evidence().searchExecution().orElseThrow() == org.libprunus.ai.outcome.SearchExecution.EXECUTED
            completion.evidence().search().first().action().queries() == ['red', 'blue']
            completion.evidence().search().last().action() instanceof SearchAction.Open
            completion.evidence().usage().quantity(Dimension.SEARCH) == new Quantity.Reported(1, PROVIDER_FIELD)
            completion.evidence().usage().quantity(Dimension.CACHE_WRITE).value() == 2
            completion.evidence().usage().quantity(Dimension.REASONING).value() == 4
        }

        where:
        delivery << [Delivery.SINGLE, Delivery.STREAM]
    }

    def "terminal completion rejects a different registration sharing the same remote model"() {
        given:
        def prepared = prepare()
        def other = prepare(search: new SearchRequest.Forced(SearchMode.NETWORK, new SearchDomains.All()),
            offer: new ToolOffer.Offered([], ToolSelectionMode.SINGLE))
        def wire = JsonOutput.toJson(envelope())
        assert settled(replay(prepared, wire))

        when:
        def completion = replay(prepared, wire, [decoderPlan: other.route().plan()])

        then:
        !settled(completion)
    }

    def "a received terminal from another physical attempt cannot complete the original response"() {
        given:
        def prepared = prepare()
        def wire = JsonOutput.toJson(envelope())

        when:
        def completion = replay(prepared, wire, [otherAttempt: true])

        then:
        !settled(completion)
    }

    def "equal deployment values from a separately compiled registration cannot attest the original response"() {
        given:
        def prepared = prepare()
        def neighbor = prepare()

        when:
        def completion = replay(prepared, JsonOutput.toJson(envelope()), [decoderPlan: neighbor.route().plan()])

        then:
        !settled(completion)
    }

    def "terminal completion rejects a changed original deadline"() {
        given:
        def prepared = prepare(delivery: delivery)
        def wire = delivery == Delivery.SINGLE ? JsonOutput.toJson(envelope()) :
            event(2, 'response.completed', [response:envelope()])

        when:
        def completion = replay(prepared, wire, [otherDeadline: true])

        then:
        !settled(completion)

        where:
        delivery << [Delivery.SINGLE, Delivery.STREAM]
    }

    def "a record handed to the decoder outside the receive boundary cannot complete the response"() {
        given:
        def prepared = prepare(delivery: delivery)
        def wire = delivery == Delivery.SINGLE ? JsonOutput.toJson(envelope()) :
            event(2, 'response.completed', [response:envelope()])
        def control = replay(prepared, wire)

        when:
        def completion = replay(prepared, wire, [direct: true])

        then:
        verifyAll {
            settled(control)
            !settled(completion)
        }

        where:
        delivery << [Delivery.SINGLE, Delivery.STREAM]
    }

    def "a streamed response is complete at exactly the record limit and incomplete one record beyond it"() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM)
        def inProgress = (1..<(count - 1)).collect {
            event(it, 'response.in_progress', [response:envelope(status:'in_progress', output:[])])
        }.join()
        def wire = event(0, 'response.created', [response:envelope(status:'in_progress', output:[])]) +
            inProgress + event(count - 1, 'response.completed', [response:envelope()])

        when:
        def completion = replay(prepared, wire)

        then:
        settled(completion) == complete

        where:
        count                    || complete
        RECEPTION.records()      || true
        RECEPTION.records() + 1  || false
    }

    def "a response record is complete at exactly the record byte limit and refused one byte beyond it"() {
        given:
        def prepared = prepare(delivery: delivery)
        def record = { text ->
            def response = envelope(output: [message(text)])
            delivery == Delivery.SINGLE ? JsonOutput.toJson(response) :
                JsonOutput.toJson([sequence_number: 2, type: 'response.completed', response: response])
        }
        def padding = 'x' * (BUDGET - record('').length() + excess)
        def wire = delivery == Delivery.SINGLE ? record(padding) : 'data: ' + record(padding) + '\n\n'

        when:
        def completion = replay(prepared, wire)

        then:
        settled(completion) == complete

        where:
        delivery        | excess || complete
        Delivery.SINGLE | 0      || true
        Delivery.SINGLE | 1      || false
        Delivery.STREAM | 0      || true
        Delivery.STREAM | 1      || false
    }

    def "cloud search usage is #expected for #usage even when a completed action exists"() {
        given:
        def search = new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All())
        def prepared = prepare(search:search, offer:new ToolOffer.Offered([], ToolSelectionMode.SINGLE))
        def output = [[type:'web_search_call', id:'action', status:'completed', action:[type:'search', query:'kite']], message()]
        def response = envelope(output:output) + usage

        when:
        def completion = replay(prepared, JsonOutput.toJson(response))

        then:
        verifyAll {
            completion.evidence().search()*.identity()*.item()*.text() == ['action']
            completion.evidence().usage().quantity(Dimension.SEARCH) == expected
        }

        where:
        usage                                         || expected
        [:]                                           || new Quantity.Unreported()
        [tool_usage: [web_search: [num_requests: 1]]]   || new Quantity.Reported(1, PROVIDER_FIELD)
        [tool_usage: [web_search: [num_requests: 0]]]   || new Quantity.Reported(0, PROVIDER_FIELD)
    }

    def "#protocol #delivery search keeps the completed action and applies its billing policy to the reported count"() {
        given:
        def search = new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All())
        def prepared = prepare(protocol: protocol, origin: origin, delivery: delivery, search: search,
            offer: new ToolOffer.Offered([], ToolSelectionMode.SINGLE))
        def output = [[type: 'web_search_call', id: 'action', status: 'completed', action: [type: 'search', query: 'kite']], message()]
        def response = envelope(output: output, tool_usage: [web_search: [num_requests: 1]])
        def wire = delivery == Delivery.SINGLE ? JsonOutput.toJson(response) : event(0, 'response.completed', [response: response])

        when:
        def completion = replay(prepared, wire)

        then:
        verifyAll {
            completion.evidence().search()*.identity()*.item()*.text() == ['action']
            completion.evidence().usage().quantity(Dimension.SEARCH) == expected
        }

        where:
        delivery << [Delivery.SINGLE, Delivery.STREAM]

        combined:
        protocol                           | origin                       || expected
        new ProtocolId('openai-responses') | 'https://api.openai.com'      || new Quantity.Reported(1, PROVIDER_FIELD)
        LocalResponsesHarness.PROTOCOL     | 'https://models.example.org' || new Quantity.Unreported()
    }

    def "an identical terminal replay produces one result while a conflicting replay or foreign response produces none"() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM)
        def initial = event(0, 'response.created', [response:envelope(status:'in_progress', output:[])])
        def ending = event(2, 'response.completed', [response:envelope()])

        when:
        def completion = replay(prepared, initial + ending + tail)

        then:
        settled(completion) == accepted

        where:
        tail                                                                                || accepted
        event(2, 'response.completed', [response:envelope()])                               || true
        event(2, 'response.completed', [response:envelope(output:[message('Different')])])  || false
        event(3, 'response.completed', [response:envelope(id:'other')])                     || false
    }

    def "missing, malformed, foreign and unsuccessful response evidence yields no result"() {
        given:
        def prepared = prepare(delivery: delivery)

        when:
        def completion = replay(prepared, wire, options)

        then:
        !settled(completion)

        where:
        delivery        | wire                                                                    | options
        Delivery.SINGLE | JsonOutput.toJson(envelope())                                           | [exchange:new ExchangeId('other')]
        Delivery.SINGLE | JsonOutput.toJson(envelope())                                           | [status:429]
        Delivery.SINGLE | JsonOutput.toJson(envelope())                                           | [media:'text/plain']
        Delivery.SINGLE | JsonOutput.toJson(envelope(output:null))                                | [:]
        Delivery.SINGLE | JsonOutput.toJson(envelope(model:'other'))                              | [:]
        Delivery.SINGLE | JsonOutput.toJson(envelope()).dropRight(1)                              | [:]
        Delivery.SINGLE | '{"id":"first","id":"second"}'                                          | [:]
        Delivery.STREAM | event(0, 'response.created', [response:envelope(status:'in_progress')]) | [:]
        Delivery.STREAM | event(2, 'response.completed', [response:envelope(status:'failed')])    | [:]
    }

    def "only contiguous text for the opened content is staged for scanning and a later complete terminal survives a preview gap"() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM)
        def position = [output_index:0, item_id:'item', content_index:0]
        def delta = event(3, 'response.output_text.delta', position + [delta:'One'])
        def wire = event(0, 'response.created', [response:envelope(status:'in_progress', output:[])]) +
            event(1, 'response.output_item.added', [output_index:0, item:[id:'item', type:'message', role:'assistant']]) +
            event(2, 'response.content_part.added', position + [part:outputText('')]) +
            delta + delta + event(5, 'response.output_text.delta', position + [delta:'orphan']) +
            event(6, 'response.completed', [response:envelope()])
        def staged = []

        when:
        def result = replay(prepared, wire, [scan: staged::add as java.util.function.Consumer])

        then:
        verifyAll {
            staged == ['One']
            result.answer().value().text() == ResponsesPeerReplies.ANSWER_TEXT
        }
    }

    def "a completed search item survives missing stream termination once under its original response and item identity"() {
        given:
        def prepared = prepare(delivery:Delivery.STREAM, offer:new ToolOffer.Offered([], ToolSelectionMode.SINGLE),
            search:new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All()))
        def item = [id:'search-item', type:'web_search_call', status:'completed', action:[type:'open_page', url:null]]
        def completed = event(3, 'response.output_item.done', [response_id:'reply', output_index:0, item:item])
        def wire = event(0, 'response.created', [response:envelope(status:'in_progress', output:[])]) + completed + completed
        def seen = []

        when:
        def result = replay(prepared, wire, [evidence: { identity, observed ->
            seen.add([identity.response().text(), identity.item().text(), observed.action()])
        }])

        then:
        verifyAll {
            !settled(result)
            seen == [['reply', 'search-item', new SearchAction.Open(new org.libprunus.ai.outcome.ReportedUrl.Null())]]
        }
    }

    def "a verified truncation discards even a syntactically complete answer and retains usage"() {
        given:
        def prepared = prepare(format:new AnswerFormat.JsonObject())
        def wire = JsonOutput.toJson(envelope(status:'incomplete', incomplete_details:[reason:'max_output_tokens'],
            output:[message('{"tag":"red"}')], usage:[output_tokens:7]))

        when:
        def result = replay(prepared, wire)

        then:
        verifyAll {
            result.answer() == new ExecutedAnswer.Invalid(OutputProblem.INCOMPLETE)
            result.evidence().usage().quantity(Dimension.OUTPUT).value() == 7
            result.evidence().usage().quantity(Dimension.SEARCH) instanceof Quantity.NotApplicable
            result.evidence().answerCitations().empty
        }
    }

    def "a streamed creation event must carry an in-progress response of the selected model under one stable identity"() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM)

        when:
        def completion = replay(prepared, opening + COMPLETED)

        then:
        settled(completion) == accepted

        where:
        opening                                                                                            || accepted
        CREATED                                                                                            || true
        event(0, 'response.created', [:])                                                                  || false
        event(0, 'response.created', [response:envelope(output:[])])                                       || false
        event(0, 'response.created', [response:envelope(status:'in_progress', model:'other', output:[])])  || false
        CREATED + event(1, 'response.in_progress', [response:envelope(status:'in_progress', id:'other', output:[])]) || false
    }

    def "a streamed failure or error event ends the response while an unknown event type is tolerated"() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM)

        when:
        def completion = replay(prepared, CREATED + middle + COMPLETED)

        then:
        settled(completion) == accepted

        where:
        middle                             || accepted
        event(1, 'response.queued', [:])   || true
        event(1, 'response.failed', [:])   || false
        event(1, 'error', [:])             || false
    }

    def "a streamed terminal event must carry a response object and an incomplete one must name a permitted reason"() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM)

        when:
        def completion = replay(prepared, CREATED + terminal)

        then:
        settled(completion) == accepted

        where:
        terminal                                                                                   || accepted
        incomplete('content_filter')                                                               || true
        incomplete('other')                                                                        || false
        event(1, 'response.completed', [:])                                                        || false
    }

    def "a conflicting replay of a sequence number ends the response only when it is or follows a terminal event"() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM)

        when:
        def completion = replay(prepared, wire)

        then:
        settled(completion) == accepted

        where:
        wire                                                                                      || accepted
        CREATED + progress(0, [note:'changed']) + COMPLETED                                       || true
        CREATED + COMPLETED + progress(0, [note:'changed'])                                       || false
        CREATED + progress(2, [:]) + COMPLETED                                                    || false
        CREATED + progress(2, [:]) + incomplete('max_output_tokens', 2)                           || false
    }

    def "an output item done event yields search evidence only for a completed search call of the bound response"() {
        given:
        def prepared = prepare(delivery:Delivery.STREAM, offer:new ToolOffer.Offered([], ToolSelectionMode.SINGLE),
            search:new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All()))
        def done = event(3, 'response.output_item.done', (bound ? [response_id:'reply'] : [:]) + fields)
        def seen = []

        when:
        replay(prepared, (bound ? CREATED : '') + done, [evidence: { identity, observed -> seen.add(identity.item().text()) }])

        then:
        seen == expected

        where:
        bound | fields                                                                                             || expected
        true  | [output_index:0, item:SEARCH_ITEM]                                                                 || ['search-item']
        false | [output_index:0, item:SEARCH_ITEM]                                                                 || []
        true  | [output_index:0, item:SEARCH_ITEM + [type:'message']]                                              || []
        true  | [output_index:0, item:SEARCH_ITEM + [status:'searching']]                                          || []
        true  | [output_index:0, item:SEARCH_ITEM - [id:'search-item']]                                            || []
        true  | [output_index:0]                                                                                   || []
        true  | [item:SEARCH_ITEM]                                                                                 || []
    }

    def "a search item reported again under a new sequence number with identical content is retained once"() {
        given:
        def prepared = prepare(delivery:Delivery.STREAM, offer:new ToolOffer.Offered([], ToolSelectionMode.SINGLE),
            search:new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All()))
        def wire = CREATED +
            event(3, 'response.output_item.done', [response_id:'reply', output_index:0, item:SEARCH_ITEM]) +
            event(4, 'response.output_item.done', [response_id:'reply', output_index:0, item:SEARCH_ITEM])
        def seen = []

        when:
        replay(prepared, wire, [evidence: { identity, observed -> seen.add(identity.item().text()) }])

        then:
        seen == ['search-item']
    }

    def "a single-delivery terminal needs a recognised status and no reported error"() {
        given:
        def prepared = prepare()

        when:
        def completion = replay(prepared, JsonOutput.toJson(response))

        then:
        settled(completion) == accepted

        where:
        response                                                                     || accepted
        envelope(error:null)                                                         || true
        envelope(status:'incomplete', incomplete_details:[reason:'content_filter'])  || true
        envelope(status:null)                                                        || false
        envelope(status:'failed')                                                    || false
        envelope(status:'in_progress')                                               || false
        envelope(error:[message:'rejected'])                                         || false
        envelope(incomplete_details:[reason:'max_output_tokens'])                    || false
        envelope(status:'incomplete', incomplete_details:[reason:'other'])           || false
    }

    def "a result on the decoder exchange paired with an original attempt of another exchange yields no completion"() {
        given:
        def prepared = prepare()
        def wire = JsonOutput.toJson(envelope())
        def sibling = { original, boundary ->
            def own = TransportSubmission.OriginalAttempt.builder(ConstructionBounds.PROFILE)
                .model(original.model())
                .exchange(EXCHANGE).route(original.route()).operation(AdmissionOperation.SINGLE)
                .destination(DESTINATION).request(prepared.request()).window(original.window())
                .cancellation(CancellationSignal.none()).build()
            TransportExchange.Result.builder(own).executeEntered().receiveLedger(boundary)
                .handoff(new HandoffEvidence.Proven(EXCHANGE, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH))
                .evidence(TransportEvidence.builder().status(200).build()).received()
        }

        when:
        def control = replay(prepared, wire)
        def completion = replay(prepared, wire, [exchange: new ExchangeId('other'), completionProof: sibling])

        then:
        verifyAll {
            settled(control)
            !settled(completion)
        }
    }

    private static String progress(int sequence, Map extra) {
        event(sequence, 'response.in_progress', [response:envelope(status:'in_progress', output:[])] + extra)
    }

    private static String incomplete(String reason, int sequence = 1) {
        event(sequence, 'response.incomplete', [response:envelope(status:'incomplete', incomplete_details:[reason:reason])])
    }
}
