package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonOutput
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.ReportedUrl
import org.libprunus.ai.outcome.SearchAction
import org.libprunus.ai.outcome.SearchExecution
import org.libprunus.ai.outcome.SearchIncompleteReason
import org.libprunus.ai.outcome.SearchPattern
import org.libprunus.ai.outcome.SearchSource
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import spock.lang.Specification

class ResponsesSearchEvidenceIntegrationSpec extends Specification {
    private static final Set UNKNOWN_FIELDS_MISSING = Set.of(SearchIncompleteReason.FIELDS_MISSING, SearchIncompleteReason.ACTION_UNRECOGNIZED)
    private static final String TARGET = 'https://example.org/kites'
    private static final SearchPattern PATTERN = new SearchPattern('wind')
    private static final ToolOffer OFFER = new ToolOffer.Offered([], ToolSelectionMode.SINGLE)
    private static final SearchRequest SEARCH = new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All())

    def 'only provable search actions count as executed and their fields retain the reported presence'() {
        given:
        def prepared = prepare(offer: OFFER, search: SEARCH)
        def wire = JsonOutput.toJson(envelope(output: [searchItem(properties), message()]))

        when:
        def completion = replay(prepared, wire)

        then:
        verifyAll {
            completion.evidence().search()*.identity()*.item()*.text() == ['lookup']
            completion.evidence().search()*.action() == [action]
            completion.evidence().search()*.reasons() == [reasonSet(reason)]
            completion.evidence().searchExecution() == Optional.of(execution)
            completion instanceof CallOutcome.Answered
            completion.answer() == new ExecutedAnswer.Candidate(new Answer.Text('One record'))
        }

        where:
        properties                                                                         || action                                                            | reason                                   | execution
        [action: [type: 'find_in_page', url: TARGET, pattern: 'wind']]                        || new SearchAction.Find(new ReportedUrl.Value(TARGET), PATTERN)        | null                                     | SearchExecution.EXECUTED
        [action: [type: 'find_in_page', pattern: 'wind']]                                     || new SearchAction.Find(new ReportedUrl.Absent(), PATTERN)             | SearchIncompleteReason.FIELDS_MISSING    | SearchExecution.EXECUTED
        [action: [type: 'find_in_page', url: null, pattern: 'wind']]                           || new SearchAction.Find(new ReportedUrl.Null(), PATTERN)               | SearchIncompleteReason.FIELDS_MISSING    | SearchExecution.EXECUTED
        [action: [type: 'find_in_page', url: TARGET]]                                         || new SearchAction.Unknown()                                        | UNKNOWN_FIELDS_MISSING    | SearchExecution.UNVERIFIED
        [:]                                                                                || new SearchAction.Unknown()                                        | SearchIncompleteReason.ACTION_MISSING    | SearchExecution.UNVERIFIED
        [action: [:]]                                                                       || new SearchAction.Unknown()                                        | UNKNOWN_FIELDS_MISSING    | SearchExecution.UNVERIFIED
        [action: [type: 'other']]                                                           || new SearchAction.Unknown()                                        | SearchIncompleteReason.ACTION_UNRECOGNIZED | SearchExecution.UNVERIFIED
        [action: [type: 'search', queries: 'kite']]                                          || new SearchAction.Unknown()                                        | UNKNOWN_FIELDS_MISSING    | SearchExecution.UNVERIFIED
        [action: [type: 'search', queries: ['kite', 1]]]                                     || new SearchAction.Unknown()                                        | UNKNOWN_FIELDS_MISSING    | SearchExecution.UNVERIFIED
        [action: [type: 'search', query: 'kite', sources: 'catalog']]                         || new SearchAction.Unknown()                                        | UNKNOWN_FIELDS_MISSING    | SearchExecution.UNVERIFIED
        [action: [type: 'search', query: 'kite', sources: [[url: TARGET]]]]                   || new SearchAction.Unknown()                                        | UNKNOWN_FIELDS_MISSING    | SearchExecution.UNVERIFIED
        [action: [type: 'search', query: 'kite', sources: [[type: 'url']]]]                   || new SearchAction.Search([], Optional.of('kite'), [new SearchSource('url', new ReportedUrl.Absent())]) | null | SearchExecution.EXECUTED
    }

    def 'a conflicting search update cannot be made trustworthy again by replaying the original fields'() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM, offer: OFFER, search: SEARCH)
        def original = [action: first]
        def revisions = []
        def stream = event(0, 'response.created', [response: envelope(status: 'in_progress', output: [])]) +
            event(1, 'response.output_item.done', [output_index: 0, item: searchItem(original)]) +
            event(2, 'response.output_item.done', [output_index: 0, item: searchItem([action: changed])]) +
            event(3, 'response.completed', [response: envelope(output: [searchItem(original), message()])])

        when:
        def completion = replay(prepared, stream, [evidence: { identity, record -> revisions.add(record) }])

        then:
        verifyAll {
            revisions.size() == 2
            revisions*.reasons() == [Set.of(), Set.of(SearchIncompleteReason.ITEM_CONFLICT)]
            completion.evidence().search()*.reasons() == [revisions.last().reasons()]
            completion.evidence().search()*.action() == [revisions.last().action()]
            completion.evidence().search().first().action() == revisions.first().action()
            completion.evidence().searchExecution() == Optional.of(SearchExecution.UNVERIFIED)
            completion instanceof CallOutcome.Answered
            completion.answer() == new ExecutedAnswer.Candidate(new Answer.Text('One record'))
        }

        where:
        first                                                        | changed
        [type: 'find_in_page', pattern: 'wind', url: TARGET]         | [type: 'find_in_page', pattern: 'rain', url: TARGET]
        [type: 'search', queries: ['kite']]                           | [type: 'search', queries: ['balloon']]
        [type: 'search', query: 'kite']                               | [type: 'search', query: 'balloon']
    }

    private static Set reasonSet(Object reason) {
        reason instanceof Set ? reason : reason == null ? Set.of() : Set.of(reason)
    }

    private static Map searchItem(Map properties) {
        [type: 'web_search_call', id: 'lookup', status: 'completed'] + properties
    }
}
