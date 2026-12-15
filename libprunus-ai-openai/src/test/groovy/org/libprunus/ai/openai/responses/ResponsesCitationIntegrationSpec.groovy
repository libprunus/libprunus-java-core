package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*

import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ProviderItemId
import org.libprunus.ai.identity.ProviderResponseId
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.AnswerContentIdentity
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.CitationTitle
import org.libprunus.json.JsonObject
import spock.lang.Specification

class ResponsesCitationIntegrationSpec extends Specification {
    private static final String OTHER_URL = 'https://example.invalid/'
    private static final String TEXT = '🪁 Kites fly higher in steady wind.'
    private static final String TITLE = 'Catalog'
    private static final AnswerContentIdentity CONTENT =
        new AnswerContentIdentity(new ProviderResponseId(RESPONSE_ID), new ProviderItemId(ITEM_ID), 0)

    private CloudResponsesHarness host

    def cleanup() {
        host?.close()
    }

    def 'a #delivery answer keeps each url citation with its title, reported offsets and the caller destination decision without fetching it'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        def annotations = [
            [type: 'url_citation', url: EXAMPLE_URL, title: TITLE, start_index: 3, end_index: 8],
            [type: 'url_citation', url: OTHER_URL, start_index: 9, end_index: 15]
        ]
        host.script.then(ResponsesPeerReplies.completed(delivery,
            ResponsesFixtures.json(reply(output: [message(TEXT, [content: [[type: 'output_text', text: TEXT, annotations: annotations]]])])) as JsonObject))

        when:
        def result = host.prepareAndSend([:], [citationDestination: { it.text() == EXAMPLE_URL }])
        def citations = result.outcome().evidence().answerCitations()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            citations.size() == 2
            citations*.citation()*.url()*.text() == [EXAMPLE_URL, OTHER_URL]
            citations*.citation()*.title() == [Optional.of(new CitationTitle(TITLE)), Optional.empty()]
            citations*.citation()*.destinationAllowed() == [true, false]
            citations*.reportedOffsets()*.map { [it.start(), it.end()] } == [Optional.of([3, 8]), Optional.of([9, 15])]
            citations*.content() == [CONTENT, CONTENT]
            citations*.citation()*.span().every { it.empty }
            result.outcome().evidence().search().empty
            host.peer.requests().size() == 1
        }

        where:
        delivery << DELIVERIES
    }

    def 'overlapping offsets keep both citations with their reported offsets and only the unverifiable span absent'() {
        given:
        host = new CloudResponsesHarness()
        def annotations = [4, 6].collect { [type: 'url_citation', url: EXAMPLE_URL, start_index: it, end_index: 12] }
        host.script.then(ResponsesPeerReplies.completed(Delivery.SINGLE,
            ResponsesFixtures.json(reply(output: [message(TEXT, [content: [[type: 'output_text', text: TEXT, annotations: annotations]]])])) as JsonObject))

        when:
        def citations = host.prepareAndSend().outcome().evidence().answerCitations()

        then:
        verifyAll {
            citations.size() == 2
            citations*.citation()*.url()*.text() == [EXAMPLE_URL, EXAMPLE_URL]
            citations*.reportedOffsets()*.map { [it.start(), it.end()] } == [Optional.of([4, 12]), Optional.of([6, 12])]
            citations*.citation()*.span().every { it.empty }
        }
    }
}
