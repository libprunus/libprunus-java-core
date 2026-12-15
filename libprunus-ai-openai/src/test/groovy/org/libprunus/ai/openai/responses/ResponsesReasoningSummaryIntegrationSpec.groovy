package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*

import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.reasoning.ReasoningEffort
import org.libprunus.ai.request.ReasoningRequest
import org.libprunus.ai.request.SummarySelection
import org.libprunus.json.JsonObject
import spock.lang.Specification

class ResponsesReasoningSummaryIntegrationSpec extends Specification {
    private static final String ENCRYPTED_CONTENT = 'ENCRYPTED-REASONING-PAYLOAD'
    private static final ReasoningRequest REQUESTED = new ReasoningRequest(Optional.of(ReasoningEffort.NONE), SummarySelection.REQUEST)
    private static final ReasoningRequest OMITTED = new ReasoningRequest(Optional.of(ReasoningEffort.NONE), SummarySelection.OMIT)

    private CloudResponsesHarness host

    def cleanup() {
        host?.close()
    }

    def 'only completed reasoning items yield a requested summary on #delivery'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery, summaries: true)
        host.script.then(ResponsesPeerReplies.completed(delivery, ResponsesFixtures.json(reply(output: items())) as JsonObject))

        when:
        def result = host.prepareAndSend(reasoning: REQUESTED)
        def evidence = result.outcome().evidence()

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('One record'))
            evidence.reasoningSummary() == Optional.of('é🪁')
            evidence.accompanyingText().empty
            evidence.search().empty
            evidence.answerCitations().empty
            host.peer.requests().size() == 1
        }

        where:
        delivery << DELIVERIES
    }

    def 'no summary is delivered on #delivery when none was requested'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery, summaries: true)
        host.script.then(ResponsesPeerReplies.completed(delivery, ResponsesFixtures.json(reply(output: items())) as JsonObject))

        when:
        def result = host.prepareAndSend(reasoning: OMITTED)
        def evidence = result.outcome().evidence()

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('One record'))
            evidence.reasoningSummary().empty
            evidence.accompanyingText().empty
        }

        where:
        delivery << DELIVERIES
    }

    def 'a malformed summary fragment suppresses the entire summary while the completed answer remains available'() {
        given:
        host = new CloudResponsesHarness(summaries: true)
        def reasoning = reasoningItem('r-first', 'Opening', 'completed')
        reasoning.summary += [fragment]
        host.script.then(ResponsesPeerReplies.completed(host.route.delivery(),
            ResponsesFixtures.json(reply(output: [reasoning, message()])) as JsonObject))

        when:
        def result = host.prepareAndSend(reasoning: REQUESTED)

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('One record'))
            result.outcome().evidence().reasoningSummary().empty
        }

        where:
        fragment << [[text: 'Missing kind'], [type: 'other', text: 'Unknown kind'], [type: 'summary_text']]
    }

    private static List items() {
        [reasoningItem('r-first', 'é', 'completed'), reasoningItem('r-second', '🪁', 'completed'),
            reasoningItem('r-third', 'unfinished', 'in_progress'), message()]
    }

    private static Map reasoningItem(String id, String text, String status) {
        [type: 'reasoning', id: id, status: status, summary: [[type: 'summary_text', text: text]], encrypted_content: ENCRYPTED_CONTENT]
    }
}
