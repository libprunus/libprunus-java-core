package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.IDENTITY
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.outputText
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.tool
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*

import groovy.json.JsonOutput
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ProviderResponseId
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.ExecutedRefusal
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.ObservedProcessing
import org.libprunus.ai.outcome.OutputProblem
import org.libprunus.ai.outcome.ResponseIdentity
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.usage.Dimension
import org.libprunus.json.JsonObject
import spock.lang.Specification

class ResponsesTerminalCandidateIntegrationSpec extends Specification {
    private enum Mixed { TEXT, FUNCTION_CALL }

    private static final List ACCEPTED_FORMATS = [
        [new AnswerFormat.JsonObject(), '{"tag":"red"}'],
        [new AnswerFormat.JsonText(json(SCHEMA)), '{"tag":"red"}'],
        [new AnswerFormat.JsonSchema(json(SCHEMA), Strictness.STRICT), '{"tag":"red"}']
    ]
    private static final List REJECTED_FORMATS = [
        [new AnswerFormat.JsonObject(), '["red"]'],
        [new AnswerFormat.JsonObject(), '{"tag":'],
        [new AnswerFormat.JsonText(json(SCHEMA)), '{"tag":17}'],
        [new AnswerFormat.JsonSchema(json(SCHEMA), Strictness.STRICT), '{"tag":"red","extra":true}'],
        [new AnswerFormat.JsonSchema(json(SCHEMA), Strictness.STRICT), '{"tag":"red","tag":"blue"}']
    ]

    private CloudResponsesHarness host

    def cleanup() {
        host?.close()
    }

    def 'a completed text answer on #delivery becomes one candidate bound to the original response with its reported usage'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(ResponsesPeerReplies.completed(delivery, json(reply()) as JsonObject))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(ResponsesPeerReplies.ANSWER_TEXT))
            result.outcome().evidence().response() == Optional.of(new ResponseIdentity(new ProviderResponseId(RESPONSE_ID), IDENTITY))
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
            result.outcome().evidence().transport().status() == Optional.of(200)
            result.outcome().evidence().processing() instanceof ObservedProcessing.Unverified
            result.outcome().evidence().search().empty
            result.outcome().evidence().searchExecution().empty
            result.handoff() instanceof HandoffEvidence.Proven
            result.handoff().basis() == HandoffBasis.TRUSTED_RESPONSE
            host.peer.requests().size() == 1
            host.peer.requests().first().method() == 'POST'
            host.peer.requests().first().target() == '/v1/responses'
        }

        where:
        delivery << DELIVERIES
    }

    def 'a completed #delivery answer that satisfies the frozen shape is a candidate: #text'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(ResponsesPeerReplies.completed(delivery, json(reply(output: [message(text)])) as JsonObject))

        when:
        def result = host.prepareAndSend(format: format)

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(text))
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }

        where:
        [delivery, format, text] << cross(DELIVERIES, ACCEPTED_FORMATS)
    }

    def 'a completed #delivery answer that violates the frozen shape is invalid output and never a candidate: #text'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(ResponsesPeerReplies.completed(delivery, json(reply(output: [message(text)])) as JsonObject))

        when:
        def result = host.prepareAndSend(format: format)

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }

        where:
        [delivery, format, text] << cross(DELIVERIES, REJECTED_FORMATS)
    }

    def 'a completed #delivery output with only a refusal is a provider refusal'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(ResponsesPeerReplies.completed(delivery, json(reply(output: [message('', [content: [REFUSAL]])])) as JsonObject))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL)
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }

        where:
        delivery << DELIVERIES
    }

    def 'a completed #delivery refusal takes precedence over #mixed and retains reported usage'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        def output = mixedOutput(mixed)
        host.script.then(ResponsesPeerReplies.completed(delivery, json(reply(output: output)) as JsonObject))

        when:
        def result = host.prepareAndSend(offer: new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE))

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL)
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }

        where:
        [delivery, mixed] << [DELIVERIES, Mixed.values().toList()].combinations()
    }

    private static List mixedOutput(Mixed mixed) {
        switch (mixed) {
            case Mixed.TEXT -> [message('', [content: [outputText('North'), REFUSAL]])]
            case Mixed.FUNCTION_CALL -> [message('', [content: [REFUSAL]]), functionCall('first')]
        }
    }

    def 'a #delivery response cut off by #reason is an incomplete execution even when the text is a valid JSON object'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(incomplete(delivery, reply(status: 'incomplete', incomplete_details: [reason: reason],
            output: [message('{"tag":"red"}')])))

        when:
        def result = host.prepareAndSend(format: new AnswerFormat.JsonObject())

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Invalid(OutputProblem.INCOMPLETE)
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
            !(result.outcome().answer() instanceof ExecutedAnswer.Candidate)
        }

        where:
        [delivery, reason] << [DELIVERIES, ['max_output_tokens', 'content_filter']].combinations()
    }

    private static final Map REFUSAL = [type: 'refusal', refusal: 'Unable to provide an answer']

    private static PeerReply incomplete(Delivery delivery, Map response) {
        switch (delivery) {
            case Delivery.SINGLE -> PeerReply.json(JsonOutput.toJson(response))
            case Delivery.STREAM -> PeerReply.events(sse(terminalRows(response, 'response.incomplete')))
            default -> throw new IllegalArgumentException("Unsupported delivery ${delivery}")
        }
    }
}
