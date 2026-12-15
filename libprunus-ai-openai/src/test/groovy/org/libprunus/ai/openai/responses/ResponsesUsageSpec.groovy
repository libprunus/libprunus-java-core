package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesUsage.SearchBilling.VERIFIED_PER_REQUEST
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json
import static org.libprunus.ai.usage.Dimension.SEARCH
import static org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD
import static org.libprunus.ai.usage.UsageIssue.COUNT_INVALID

import org.libprunus.ai.usage.Quantity
import org.libprunus.ai.usage.UsageCheck
import org.libprunus.json.JsonObject
import spock.lang.Specification

class ResponsesUsageSpec extends Specification {
    def 'verified search billing reads only the provider request count and preserves missing or invalid counts as unreported'() {
        given:
        def response = json([tool_usage: [web_search: webSearch], usage: [output_tokens: 6]]) as JsonObject

        when:
        def usage = ResponsesUsage.read(response, VERIFIED_PER_REQUEST)

        then:
        verifyAll {
            usage.quantity(SEARCH) == expected
            usage.checks() == checks
        }

        where:
        webSearch           || expected                                  | checks
        [num_requests: 2]   || new Quantity.Reported(2, PROVIDER_FIELD)    | []
        [num_requests: 0]   || new Quantity.Reported(0, PROVIDER_FIELD)    | []
        [:]                 || new Quantity.Unreported()                 | []
        [num_requests: '2'] || new Quantity.Unreported()                 | []
        [num_requests: -1]  || new Quantity.Unreported()                 | [new UsageCheck(COUNT_INVALID, Set.of(SEARCH))]
    }
}
