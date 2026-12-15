package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*
import static org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD

import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.SearchExecution
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import org.libprunus.json.JsonObject
import spock.lang.Specification

class ResponsesSearchBillingIntegrationSpec extends Specification {
    private static final Map ON_DEMAND = [offer: new ToolOffer.Offered([], ToolSelectionMode.SINGLE),
        search: new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All())]
    private static final List BILLING_CASES = [
        [toolUsage: [web_search: [num_requests: 1]], quantity: new Quantity.Reported(1, PROVIDER_FIELD)],
        [toolUsage: [web_search: [num_requests: 0]], quantity: new Quantity.Reported(0, PROVIDER_FIELD)],
        [toolUsage: [web_search: [num_requests: 2]], quantity: new Quantity.Reported(2, PROVIDER_FIELD)],
        [toolUsage: null, quantity: new Quantity.Unreported()]
    ]

    private CloudResponsesHarness host

    def cleanup() {
        host?.close()
    }

    def 'a #delivery call with search off has no search quantity whatever the response reports'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(ResponsesPeerReplies.completed(delivery, ResponsesFixtures.json(reply(tool_usage: [web_search: [num_requests: 2]])) as JsonObject))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().evidence().usage().quantity(Dimension.SEARCH) instanceof Quantity.NotApplicable
            result.outcome().evidence().searchExecution().empty
        }

        where:
        delivery << DELIVERIES
    }

    def 'two search actions remain two observations when cloud reports #billing.quantity on #delivery'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        def output = [searchItem('first', [action: [type: 'search', query: 'kite']]),
            searchItem('second', [action: [type: 'open_page', url: EXAMPLE_URL]]), message()]
        host.script.then(ResponsesPeerReplies.completed(delivery, ResponsesFixtures.json(reply(output: output) + (billing.toolUsage == null ? [:] : [tool_usage: billing.toolUsage])) as JsonObject))

        when:
        def result = host.prepareAndSend(ON_DEMAND)

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().evidence().search().size() == 2
            result.outcome().evidence().searchExecution() == Optional.of(SearchExecution.EXECUTED)
            result.outcome().evidence().usage().quantity(Dimension.SEARCH) == billing.quantity
            !(result.outcome().evidence().usage().quantity(Dimension.SEARCH) instanceof Quantity.NotApplicable)
        }

        where:
        [delivery, billing] << [DELIVERIES, BILLING_CASES].combinations()
    }
}
