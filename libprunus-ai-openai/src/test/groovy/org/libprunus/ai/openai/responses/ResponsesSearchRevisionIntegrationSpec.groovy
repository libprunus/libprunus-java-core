package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonOutput
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.outcome.ReportedUrl
import org.libprunus.ai.outcome.SearchAction
import org.libprunus.ai.outcome.SearchExecution
import org.libprunus.ai.outcome.SearchIncompleteReason
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import spock.lang.Specification

class ResponsesSearchRevisionIntegrationSpec extends Specification {
    private static final String TARGET = 'https://example.org/reference'

    def 'only the installed projection can complete its request when the same registration is compiled twice'() {
        given:
        def prepared = prepare()
        def installed = prepared.route().plan()
        def neighbor = ResponsesProtocol.provider().compile(installed.registration())
        def wire = JsonOutput.toJson(envelope())

        when:
        def result = replay(prepared, wire, [decoderPlan: original ? installed : neighbor])

        then:
        settled(result) == original

        where:
        original << [true, false]
    }

    def 'the terminal response reconciles a streamed item by identity when the action is #scenario'() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM, offer: new ToolOffer.Offered([], ToolSelectionMode.SINGLE),
            search: new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All()))
        def opened = event(0, 'response.created', [response: envelope(status: 'in_progress', output: [])])
        def observed = event(1, 'response.output_item.done', [response_id: 'reply', output_index: 0, item: item(first)])
        def terminal = event(2, 'response.completed', [response: envelope(output: [item(last), message()])])

        when:
        def result = replay(prepared, opened + observed + terminal)

        then:
        verifyAll {
            result.evidence().search()*.identity()*.item()*.text() == ['lookup']
            result.evidence().search()*.action() == [new SearchAction.Open(new ReportedUrl.Value(TARGET))]
            result.evidence().search()*.reasons() == [reason == null ? Set.of() : Set.of(reason)]
            result.evidence().searchExecution() == Optional.of(execution)
            result.answer().value().text() == 'One record'
        }

        where:
        scenario     | first                         | last                                    || reason                               | execution
        'replayed'   | [type:'open_page',url:TARGET] | [type:'open_page',url:TARGET]           || null                                 | SearchExecution.EXECUTED
        'enriched'   | [type:'open_page']            | [type:'open_page',url:TARGET]           || null                                 | SearchExecution.EXECUTED
        'incomplete' | [type:'open_page',url:TARGET] | [type:'open_page']                      || null                                 | SearchExecution.EXECUTED
        'conflicted' | [type:'open_page',url:TARGET] | [type:'open_page',url:null]             || SearchIncompleteReason.ITEM_CONFLICT | SearchExecution.UNVERIFIED
    }

    def 'a streamed search merges independently reported fields and preserves an explicitly empty source list'() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM, offer: new ToolOffer.Offered([], ToolSelectionMode.SINGLE),
            search: new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All()))
        def source = [type: 'url', url: TARGET]
        def opened = event(0, 'response.created', [response: envelope(status: 'in_progress', output: [])])
        def first = event(1, 'response.output_item.done', [output_index: 0, item: item(firstAction)])
        def update = event(2, 'response.output_item.done', [output_index: 0, item: item([type: 'search', sources: [source]])])
        def terminal = event(3, 'response.completed', [response: envelope(output: [item(firstAction), message()])])
        def revisions = []

        when:
        def result = replay(prepared, opened + first + update + terminal, [evidence: { identity, observed ->
            revisions.add(observed)
        }])

        then:
        verifyAll {
            revisions.size() == 2
            revisions*.identity()*.item()*.text() == ['lookup', 'lookup']
            result.evidence().search()*.action() == [revisions.last().action()]
            result.evidence().search()*.reasons() == [revisions.last().reasons()]
            result.evidence().search().first().action().queries() == ['catalog']
            result.evidence().search().first().action().sources()*.url() == expectedSources
            result.evidence().search().first().reasons() == (reason == null ? Set.of() : Set.of(reason))
        }

        where:
        firstAction                                             || expectedSources                  | reason
        [type: 'search', queries: ['catalog']]                  || [new ReportedUrl.Value(TARGET)]  | null
        [type: 'search', queries: ['catalog'], sources: []]     || []                               | SearchIncompleteReason.ITEM_CONFLICT
    }

    private static Map item(Map action) {
        [type:'web_search_call', id:'lookup', status:'completed', action:action]
    }
}
