package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.SearchAction
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import spock.lang.Specification

class ResponsesSearchPreviewBoundsIntegrationSpec extends Specification {
    private static final String IDENTIFIER = 'entry-search'
    private static final Map ITEM = [id: IDENTIFIER, type: 'web_search_call', status: 'completed',
        action: [type: 'search', query: 'catalog']]
    private static final String OPENED = event(0, 'response.created', [response: envelope(status: 'in_progress', output: [])])
    private static final String ENDED = event(3, 'response.completed', [response: envelope()])
    private static final int OBSERVATION_BYTES = 32_768

    def 'only a bounded completed search item exposes a preview without affecting terminal output'() {
        given:
        def limits = ReceptionLimits.builder().records(RECEPTION.records()).recordBytes(RECEPTION.recordBytes())
            .observationBytes(observationBytes).build()
        def prepared = prepare(delivery: Delivery.STREAM, reception: limits,
            offer: new ToolOffer.Offered([], ToolSelectionMode.SINGLE), search: new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All()))
        def frame = event(1, 'response.output_item.done', fields)
        def wire = (opened ? OPENED + frame : frame + OPENED) + ENDED
        def observations = []

        when:
        def completion = replay(prepared, wire, [evidence: { identity, observed -> observations.add([identity.item().text(), observed.action()]) }])

        then:
        verifyAll {
            completion.answer().value().text() == ResponsesPeerReplies.ANSWER_TEXT
            observations == (visible ? [[IDENTIFIER, new SearchAction.Search([], Optional.of('catalog'), [])]] : [])
            completion.evidence().search()*.identity()*.item()*.text() == (visible ? [IDENTIFIER] : [])
        }

        where:
        opened | fields                                                                           | observationBytes  || visible
        true   | [output_index: 0, item: ITEM]                                                    | OBSERVATION_BYTES || true
        false  | [output_index: 0, item: ITEM]                                                    | OBSERVATION_BYTES || false
        true   | [output_index: 0]                                                                | OBSERVATION_BYTES || false
        true   | [output_index: 0, item: ITEM + [type: 'message']]                                | OBSERVATION_BYTES || false
        true   | [output_index: 0, item: ITEM + [status: 'in_progress']]                          | OBSERVATION_BYTES || false
        true   | [output_index: -1, item: ITEM]                                                   | OBSERVATION_BYTES || false
        true   | [output_index: 0, item: ITEM + [id: ' ']]                                        | OBSERVATION_BYTES || false
        true   | [output_index: 0, item: ITEM + [id: 'x' * (ConstructionBounds.PROFILE.identifierLength() + 1)]] | OBSERVATION_BYTES || false
        true   | [output_index: 0, item: ITEM]                                                    | 0                 || false
    }
}
