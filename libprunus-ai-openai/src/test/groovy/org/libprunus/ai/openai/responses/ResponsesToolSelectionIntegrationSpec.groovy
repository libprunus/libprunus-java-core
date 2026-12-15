package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.tool
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.ProviderCallId
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.OutputProblem
import org.libprunus.ai.outcome.ToolChoice
import org.libprunus.ai.protocol.SingleCallDecoder.End
import org.libprunus.ai.protocol.SingleCallDecoder.Invocation
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.usage.Dimension
import org.libprunus.json.JsonObject
import spock.lang.Specification

class ResponsesToolSelectionIntegrationSpec extends Specification {
    private enum Fault { UNKNOWN_NAME, DUPLICATE_CALL_ID, MISSING_CALL_ID, OVERSIZE_CALL_ID, ARGUMENTS_NOT_JSON, ARGUMENTS_VIOLATE_SCHEMA,
        ARGUMENTS_NOT_OBJECT, ARGUMENTS_REPEAT_NAME, ITEM_PENDING, UNEXPECTED_NAMESPACE }

    private CloudResponsesHarness host

    def cleanup() {
        host?.close()
    }

    def 'a complete #delivery function group is selected in the original order with the accompanying text'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(ResponsesPeerReplies.completed(delivery, json(reply(output: [functionCall('first'), message('Checking'),
            functionCall('second', [arguments: '{"tag":"blue"}'])])) as JsonObject))

        when:
        def result = host.prepareAndSend(offer: new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.ToolCalls
            result.outcome().choices() == [
                new ToolChoice(tool().reference(), new ProviderCallId('first'), json([tag: 'red'])),
                new ToolChoice(tool().reference(), new ProviderCallId('second'), json([tag: 'blue']))
            ]
            result.outcome().evidence().accompanyingText() == Optional.of('Checking')
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
            host.peer.requests().size() == 1
        }

        where:
        delivery << DELIVERIES
    }

    def 'a #delivery group with #fault is one invalid selection that keeps usage and offers no call'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        def response = reply(output: group(fault))
        def expected = switch (fault) {
            case Fault.UNKNOWN_NAME -> Optional.of(Invocation.Problem.UNDECLARED)
            case Fault.ARGUMENTS_NOT_JSON, Fault.ARGUMENTS_VIOLATE_SCHEMA, Fault.ARGUMENTS_NOT_OBJECT,
                Fault.ARGUMENTS_REPEAT_NAME -> Optional.of(Invocation.Problem.INVALID_ARGUMENTS)
            case Fault.DUPLICATE_CALL_ID, Fault.MISSING_CALL_ID, Fault.OVERSIZE_CALL_ID, Fault.ITEM_PENDING,
                Fault.UNEXPECTED_NAMESPACE -> Optional.empty()
        }
        host.script.then(ResponsesPeerReplies.completed(delivery, json(response) as JsonObject))

        when:
        def result = host.prepareAndSend(offer: new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Invalid(OutputProblem.TOOL_SELECTION_INVALID)
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
            !(result.outcome() instanceof CallOutcome.ToolCalls)
            host.peer.requests().size() == 1
        }
        def original = result.reply().orElseThrow()
        if (expected.present) {
            assert !response.output.empty
            assert original.parts().size() == response.output.size()
            assert original.invocations().size() == 2
            def accepted = original.invocations().first()
            def rejected = original.invocations().last()
            verifyAll {
                original.end() == End.TOOL_CALLS
                original.parts() == json(response.output).elements()
                accepted instanceof Invocation.Accepted
                accepted.choice() == new ToolChoice(tool().reference(), new ProviderCallId('first'), json([tag: 'red']))
                rejected instanceof Invocation.Rejected
                rejected.call() == new ProviderCallId('second')
                rejected.problem() == expected.get()
                rejected.wireName() == response.output.last().name
                rejected.arguments() == json(response.output.last().arguments)
                result.outcome().evidence().accompanyingText() == Optional.of('Checking')
            }
        } else {
            assert original.invocations().empty
        }

        where:
        [delivery, fault] << [DELIVERIES, Fault.values()].combinations()
    }

    def 'two otherwise valid #delivery calls cannot be selected under a single-choice offer'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(ResponsesPeerReplies.completed(delivery, json(reply(output: [functionCall('first'), functionCall('second')])) as JsonObject))

        when:
        def result = host.prepareAndSend(offer: new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE))

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Invalid(OutputProblem.TOOL_SELECTION_INVALID)
            !(result.outcome() instanceof CallOutcome.ToolCalls)
            result.reply().orElseThrow().invocations().empty
            host.peer.requests().size() == 1
        }

        where:
        delivery << DELIVERIES
    }

    private static List group(Fault fault) {
        def valid = functionCall('first')
        def text = message('Checking')
        switch (fault) {
            case Fault.UNKNOWN_NAME -> [valid, text, functionCall('second', [name: 'other'])]
            case Fault.DUPLICATE_CALL_ID -> [valid, functionCall('first', [id: 'call-again'])]
            case Fault.MISSING_CALL_ID -> [valid, functionCall('second', [call_id: null])]
            case Fault.OVERSIZE_CALL_ID -> [valid, functionCall('second', [call_id: 'x' * (ConstructionBounds.PROFILE.identifierLength() + 1)])]
            case Fault.ARGUMENTS_NOT_JSON -> [valid, text, functionCall('second', [arguments: '{"tag":'])]
            case Fault.ARGUMENTS_VIOLATE_SCHEMA -> [valid, text, functionCall('second', [arguments: '{"tag":17}'])]
            case Fault.ARGUMENTS_NOT_OBJECT -> [valid, text, functionCall('second', [arguments: '["red"]'])]
            case Fault.ARGUMENTS_REPEAT_NAME -> [valid, text, functionCall('second', [arguments: '{"tag":"red","tag":"blue"}'])]
            case Fault.ITEM_PENDING -> [valid, functionCall('second', [status: 'in_progress'])]
            case Fault.UNEXPECTED_NAMESPACE -> [valid, functionCall('second', [namespace: 'extra'])]
        }
    }
}
