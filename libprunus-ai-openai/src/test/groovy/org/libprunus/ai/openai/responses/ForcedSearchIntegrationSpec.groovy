package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.body
import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.frozen
import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.openIn
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.tool

import org.libprunus.ai.client.Preparation
import org.libprunus.ai.client.PreparationProblem
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.search.DomainName
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import spock.lang.Specification

class ForcedSearchIntegrationSpec extends Specification {
    private static final List SOURCES = ['web_search_call.action.sources', 'reasoning.encrypted_content']
    private static final Map REASONING_ONLY = [include: ['reasoning.encrypted_content']]
    private static final Map INCLUDE_SOURCES = [include: SOURCES]
    private static final Map REQUIRED_SEARCH = [tool_choice: [type: 'allowed_tools', mode: 'required', tools: [[type: 'web_search']]]]
    private static final Map NO_MEMBER = [:]
    private static final Map ALLOWED_EXAMPLE = [filters: [allowed_domains: ['example.org']]]
    private static final Map NETWORK_SEARCH = [type: 'web_search', external_web_access: true]
    private static final Map OFFLINE_SEARCH = [type: 'web_search', external_web_access: false]
    private static final ToolOffer FUNCTION_OFFER = new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE)
    private static final ToolOffer NO_FUNCTION_OFFER = new ToolOffer.Offered([], ToolSelectionMode.SINGLE)

    private final List<CloudResponsesHarness> harnesses = []

    def cleanup() {
        CloudResponsesHarness.closeAll(harnesses)
    }

    def 'the #delivery route with #label sends its own tools, source include and choice'() {
        given:
        def harness = openIn([delivery: delivery, search: search, offer: offer] + registered, harnesses)

        when:
        def preparation = harness.prepare(search: search, offer: offer)
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.containsKey('tools') == hasTools
            (wire.tools ?: [])*.type == toolTypes
            (wire.tools ?: []).findAll { it.type == 'web_search' } == searchTools
            wire.subMap(['include']) == includeMember
            wire.subMap(['tool_choice']) == choiceMember
        }

        where:
        [delivery, label, registered, search, offer, hasTools, toolTypes, searchTools, includeMember, choiceMember] << searchRows()
    }

    private static List searchRows() {
        def all = new SearchDomains.All()
        def named = new SearchDomains.Named([new DomainName('example.org')])
        def rows = [
            ['search off beside a function', [:], new SearchRequest.Off(), FUNCTION_OFFER, true, ['function'], [], REASONING_ONLY, NO_MEMBER],
            ['search off and an answer-only offer', [:], new SearchRequest.Off(), new ToolOffer.AnswerOnly(), false, [], [], REASONING_ONLY, NO_MEMBER],
            ['on-demand network search', [:], new SearchRequest.OnDemand(SearchMode.NETWORK, all), NO_FUNCTION_OFFER, true,
                ['web_search'], [NETWORK_SEARCH], INCLUDE_SOURCES, NO_MEMBER],
            ['on-demand offline search', [:], new SearchRequest.OnDemand(SearchMode.OFFLINE, all), NO_FUNCTION_OFFER, true,
                ['web_search'], [OFFLINE_SEARCH], INCLUDE_SOURCES, NO_MEMBER],
            ['on-demand offline search for a named domain beside a function', [:], new SearchRequest.OnDemand(SearchMode.OFFLINE, named),
                FUNCTION_OFFER, true, ['function', 'web_search'], [OFFLINE_SEARCH + ALLOWED_EXAMPLE], INCLUDE_SOURCES, NO_MEMBER],
            ['on-demand network search for a named domain', [:], new SearchRequest.OnDemand(SearchMode.NETWORK, named),
                NO_FUNCTION_OFFER, true, ['web_search'], [NETWORK_SEARCH + ALLOWED_EXAMPLE], INCLUDE_SOURCES, NO_MEMBER],
            ['forced network search beside a function', [:], new SearchRequest.Forced(SearchMode.NETWORK, all), FUNCTION_OFFER,
                true, ['function', 'web_search'], [NETWORK_SEARCH], INCLUDE_SOURCES, REQUIRED_SEARCH],
            ['forced network search for a named domain', [:], new SearchRequest.Forced(SearchMode.NETWORK, named), NO_FUNCTION_OFFER,
                true, ['web_search'], [NETWORK_SEARCH + ALLOWED_EXAMPLE], INCLUDE_SOURCES, REQUIRED_SEARCH],
            ['forced offline search where offline search is registered beside forcing', [offlineSearch: true], new SearchRequest.Forced(SearchMode.OFFLINE, all),
                NO_FUNCTION_OFFER, true, ['web_search'], [OFFLINE_SEARCH], INCLUDE_SOURCES, REQUIRED_SEARCH]]
        expand(rows)
    }

    def 'the #delivery route refuses #label with the original problem, freezes nothing and sends nothing'() {
        given:
        def harness = openIn([delivery: delivery, search: search, offer: NO_FUNCTION_OFFER] + registered, harnesses)

        when:
        def preparation = harness.prepare(search: search, offer: NO_FUNCTION_OFFER)

        then:
        verifyAll {
            preparation == new Preparation.Refused(PreparationProblem.CAPABILITY_UNSUPPORTED)
            frozen(preparation) == null
            harness.peer.requests().empty
        }

        where:
        [delivery, label, registered, search] << refusalRows()
    }

    private static List refusalRows() {
        def all = new SearchDomains.All()
        def example = new SearchDomains.Named([new DomainName('example.org')])
        def onlyExample = [searchDomains: [(SearchMode.OFFLINE): example]]
        expand([
            ['forced search on a route that cannot force it', [canForceSearch: false], new SearchRequest.Forced(SearchMode.NETWORK, all)],
            ['offline search the route does not register', [offlineSearch: false], new SearchRequest.OnDemand(SearchMode.OFFLINE, all)],
            ['forced offline search the route does not register', [canForceSearch: true, offlineSearch: false],
                new SearchRequest.Forced(SearchMode.OFFLINE, all)],
            ['network search the route does not register', onlyExample, new SearchRequest.OnDemand(SearchMode.NETWORK, example)],
            ['all domains where only a named domain is registered', onlyExample, new SearchRequest.OnDemand(SearchMode.OFFLINE, all)],
            ['a named domain outside the registered ones', onlyExample,
                new SearchRequest.OnDemand(SearchMode.OFFLINE, new SearchDomains.Named([new DomainName('else-example.org')]))]])
    }

    private static List expand(List rows) {
        def result = []
        for (delivery in [Delivery.SINGLE, Delivery.STREAM]) {
            for (row in rows) {
                result << [delivery] + row
            }
        }
        result
    }
}
