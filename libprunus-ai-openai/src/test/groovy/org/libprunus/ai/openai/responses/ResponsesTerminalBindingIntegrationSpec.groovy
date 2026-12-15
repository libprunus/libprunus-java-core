package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.bytes
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.envelope
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*

import groovy.json.JsonOutput
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies.FrameStyle
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.usage.Dimension
import spock.lang.Specification

class ResponsesTerminalBindingIntegrationSpec extends Specification {
    private enum Single { WRONG_MODEL, WRONG_OBJECT, STATUS_IN_PROGRESS, OUTPUT_NULL, TRUNCATED_JSON, DUPLICATE_KEY, PLAIN_TEXT_MEDIA, SHORT_BODY }
    private enum Stream { BAD_EVENT_NAME, NO_TYPE, NON_OBJECT, BAD_START_STATUS, FOREIGN_START_MODEL, LONG_ID,
        SAME_SEQUENCE_OTHER_END, SAME_SEQUENCE_INCOMPLETE, EXTRA_TERMINAL, MISSING_TERMINAL, TERMINAL_OTHER_ID,
        TERMINAL_OTHER_MODEL, TERMINAL_STATUS_DISAGREES, UNTERMINATED_LAST_FRAME }

    private CloudResponsesHarness host

    def cleanup() {
        host?.close()
    }

    def 'the original single envelope releases its answer and usage'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.SINGLE)
        host.script.then(PeerReply.json(JsonOutput.toJson(reply())))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(ResponsesPeerReplies.ANSWER_TEXT))
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
            host.peer.requests().size() == 1
        }
    }

    def 'the original stream releases its answer and usage'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        host.script.then(PeerReply.events(sse(terminalRows(reply()))))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(ResponsesPeerReplies.ANSWER_TEXT))
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
            host.peer.requests().size() == 1
        }
    }

    def 'a single response that differs from the original envelope is uncertain with no usage: #scenario'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.SINGLE)
        host.script.then(single(scenario))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == null
            host.peer.requests().size() == 1
        }

        where:
        scenario << Single.values().toList()
    }

    def 'a stream whose events or terminal disagree is uncertain with no usage: #scenario'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        host.script.then(stream(scenario))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == null
            host.peer.requests().size() == 1
        }

        where:
        scenario << Stream.values().toList()
    }

    private static PeerReply single(Single scenario) {
        def json = JsonOutput.toJson(reply())
        switch (scenario) {
            case Single.WRONG_MODEL -> PeerReply.json(JsonOutput.toJson(reply(model: 'other')))
            case Single.WRONG_OBJECT -> PeerReply.json(JsonOutput.toJson(reply(object: 'chat.completion')))
            case Single.STATUS_IN_PROGRESS -> PeerReply.json(JsonOutput.toJson(reply(status: 'in_progress')))
            case Single.OUTPUT_NULL -> PeerReply.json(JsonOutput.toJson(reply(output: null)))
            case Single.TRUNCATED_JSON -> PeerReply.json(json.dropRight(1))
            case Single.DUPLICATE_KEY -> PeerReply.json('{"id":"first","id":"second"}')
            case Single.PLAIN_TEXT_MEDIA -> PeerReply.sized(200, ['Content-Type': ['text/plain']], bytes(json))
            case Single.SHORT_BODY -> PeerReply.truncated('application/json', bytes(json))
        }
    }

    private static PeerReply stream(Stream scenario) {
        def completed = reply()
        def opening = ['response.created', [response: envelope(status: 'in_progress', output: [])]]
        def terminal = ['response.completed', [response: completed]]
        def wire = switch (scenario) {
            case Stream.BAD_EVENT_NAME -> sse([opening]) + 'event: response.in_progress\n' + sse([['response.completed', [response: completed], 1]], FrameStyle.UNNAMED_EVENTS)
            case Stream.NO_TYPE -> sse([opening, ['ignored', [type: null]], terminal])
            case Stream.NON_OBJECT -> sse([opening]) + 'data: []\n\n' + sse([['response.completed', [response: completed], 1]], FrameStyle.UNNAMED_EVENTS)
            case Stream.BAD_START_STATUS -> sse([['response.created', [response: completed]], terminal])
            case Stream.FOREIGN_START_MODEL -> sse([['response.created', [response: envelope(status: 'in_progress', model: 'other')]], terminal])
            case Stream.LONG_ID -> sse([['response.created', [response: envelope(status: 'in_progress',
                id: 'x' * (ConstructionBounds.PROFILE.identifierLength() + 1))]], terminal])
            case Stream.SAME_SEQUENCE_OTHER_END -> sse([opening, ['response.completed', [response: completed], 0]])
            case Stream.SAME_SEQUENCE_INCOMPLETE -> sse([opening, ['response.incomplete',
                [response: envelope(status: 'incomplete', incomplete_details: [reason: 'max_output_tokens'])], 0]])
            case Stream.EXTRA_TERMINAL -> sse([opening, terminal, ['response.completed', [response: completed]]])
            case Stream.MISSING_TERMINAL -> sse([opening])
            case Stream.TERMINAL_OTHER_ID -> sse([opening, ['response.completed', [response: reply(id: 'other')]]])
            case Stream.TERMINAL_OTHER_MODEL -> sse([opening, ['response.completed', [response: reply(model: 'other')]]])
            case Stream.TERMINAL_STATUS_DISAGREES -> sse([opening, ['response.completed', [response: reply(status: 'failed')]]])
            case Stream.UNTERMINATED_LAST_FRAME -> sse([opening, terminal]).dropRight(1)
        }
        PeerReply.events(wire)
    }
}
