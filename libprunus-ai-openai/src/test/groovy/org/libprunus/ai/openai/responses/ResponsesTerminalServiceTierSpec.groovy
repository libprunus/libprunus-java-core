package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.replay
import static org.libprunus.ai.openai.responses.ResponsesData.scenario
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.envelope
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.tool
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*
import static org.libprunus.ai.outcome.ProcessingEvidenceBasis.TRUSTED_RESPONSE

import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ProviderCallId
import org.libprunus.ai.identity.ProviderResponseId
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.ExecutedRefusal
import org.libprunus.ai.outcome.ObservedProcessing
import org.libprunus.ai.outcome.OutputProblem
import org.libprunus.ai.outcome.ResponseIdentity
import org.libprunus.ai.outcome.ToolChoice
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.usage.Dimension
import spock.lang.Specification

class ResponsesTerminalServiceTierSpec extends Specification {
    private enum Evidence { STANDARD, DIFFERENT, UNVERIFIED }
    private enum Fault { FOREIGN_ID, SECOND_TERMINAL, FOREIGN_ATTEMPT }

    def 'the terminal answer alone binds its response identity and reports #expected for #fields'() {
        given:
        def selected = selectedStream()
        def prepared = encode(selected)
        def response = reply(fields + [usage: [output_tokens: 0]])
        def wire = sse([['response.completed', [response: response]]])

        when:
        def outcome = replay(prepared, wire)

        then:
        verifyAll {
            outcome instanceof CallOutcome.Answered
            outcome.answer() == new ExecutedAnswer.Candidate(new Answer.Text(ResponsesPeerReplies.ANSWER_TEXT))
            outcome.evidence().response() == identityOf(selected)
            outcome.evidence().processing() == processingOf(selected, expected)
            reported(outcome.evidence().usage(), Dimension.OUTPUT) == 0L
        }

        where:
        fields                        || expected
        [service_tier: 'default']     || Evidence.STANDARD
        [service_tier: 'flex']        || Evidence.DIFFERENT
        [service_tier: 'scale']       || Evidence.DIFFERENT
        [service_tier: 'priority']    || Evidence.DIFFERENT
        [service_tier: 'fast']        || Evidence.DIFFERENT
        [service_tier: 'ultrafast']   || Evidence.DIFFERENT
        [service_tier: 'auto']        || Evidence.UNVERIFIED
        [:]                           || Evidence.UNVERIFIED
        [service_tier: null]          || Evidence.UNVERIFIED
        [service_tier: 1]             || Evidence.UNVERIFIED
        [service_tier: 'other']       || Evidence.UNVERIFIED
        [service_tier: 'Default']     || Evidence.UNVERIFIED
        [service_tier: ' default ']   || Evidence.UNVERIFIED
    }

    def 'the original tool selection and usage retain #expected processing for #fields'() {
        given:
        def function = tool()
        def selected = selectedStream(offer: new ToolOffer.Offered([function], ToolSelectionMode.SINGLE))
        def prepared = encode(selected)
        def response = reply(fields + [output: [functionCall('first')]])
        def wire = sse(terminalRows(response))

        when:
        def outcome = replay(prepared, wire)

        then:
        verifyAll {
            outcome instanceof CallOutcome.ToolCalls
            outcome.choices() == [new ToolChoice(function.reference(), new ProviderCallId('first'), json([tag: 'red']))]
            outcome.evidence().response() == identityOf(selected)
            outcome.evidence().processing() == processingOf(selected, expected)
            reported(outcome.evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }

        where:
        fields                     || expected
        [service_tier: 'default']  || Evidence.STANDARD
        [service_tier: 'priority'] || Evidence.DIFFERENT
        [:]                        || Evidence.UNVERIFIED
    }

    def 'the nested completion #fields alone determines processing despite #earlier in the opening and event root'() {
        given:
        def selected = selectedStream()
        def prepared = encode(selected)
        def opening = envelope(status: 'in_progress', output: [], service_tier: earlier)
        def wire = sse([['response.created', [response: opening]],
                        ['response.completed', [service_tier: earlier, response: reply(fields)]]])

        when:
        def outcome = replay(prepared, wire)

        then:
        verifyAll {
            outcome instanceof CallOutcome.Answered
            outcome.evidence().processing() == processingOf(selected, expected)
            outcome.evidence().response() == identityOf(selected)
            reported(outcome.evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }

        where:
        earlier    | fields                     || expected
        'default'  | [:]                        || Evidence.UNVERIFIED
        'default'  | [service_tier: 'priority'] || Evidence.DIFFERENT
        'priority' | [service_tier: 'default']  || Evidence.STANDARD
    }

    def 'a completed refusal retains its independently verified processing and usage'() {
        given:
        def selected = selectedStream()
        def prepared = encode(selected)
        def refused = message() + [content: [[type: 'refusal', refusal: 'Unable to provide an answer']]]
        def wire = sse(terminalRows(reply(service_tier: 'default', output: [refused])))

        when:
        def outcome = replay(prepared, wire)

        then:
        verifyAll {
            outcome.answer() == new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL)
            outcome.evidence().processing() == processingOf(selected, Evidence.STANDARD)
            outcome.evidence().response() == identityOf(selected)
            reported(outcome.evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }
    }

    def 'an incomplete response keeps its usage without verifying default processing'() {
        given:
        def selected = selectedStream()
        def prepared = encode(selected)
        def response = reply(status: 'incomplete', incomplete_details: [reason: 'max_output_tokens'], service_tier: 'default')
        def wire = sse(terminalRows(response, 'response.incomplete'))

        when:
        def outcome = replay(prepared, wire)

        then:
        verifyAll {
            outcome.answer() == new ExecutedAnswer.Invalid(OutputProblem.INCOMPLETE)
            outcome.evidence().processing() instanceof ObservedProcessing.Unverified
            outcome.evidence().response() == identityOf(selected)
            reported(outcome.evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }
    }

    def 'reopening the identical selected request cannot recover processing authority'() {
        given:
        def selected = selectedStream()
        def fresh = encode(selected)
        def projection = selected.input.plan().projection(selected.operation)
        def reopened = projection.reopen(selected.input, selected.budget, fresh.request())
        def wire = sse(terminalRows(reply(service_tier: 'default')))

        when:
        def outcome = replay(reopened, wire)

        then:
        verifyAll {
            outcome instanceof CallOutcome.Answered
            outcome.evidence().processing() instanceof ObservedProcessing.Unverified
            outcome.evidence().response() == identityOf(selected)
            reported(outcome.evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }
    }

    def 'an ordinary unbound stream cannot verify processing from a default completion'() {
        given:
        def ordinary = scenario([delivery: Delivery.STREAM]) { registration, operation -> OpenAi.protocols() }
        def prepared = encode(ordinary)
        def wire = sse(terminalRows(reply(service_tier: 'default')))

        when:
        def outcome = replay(prepared, wire)

        then:
        verifyAll {
            outcome instanceof CallOutcome.Answered
            outcome.evidence().processing() instanceof ObservedProcessing.Unverified
            outcome.evidence().response() == identityOf(ordinary)
            reported(outcome.evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
        }
    }

    def 'a selected default completion with #fault releases no response identity, usage or processing evidence'() {
        given:
        def prepared = encode(selectedStream())
        def terminal = reply(service_tier: 'default')
        def rows = terminalRows(terminal)
        def options = [:]
        switch (fault) {
            case Fault.FOREIGN_ID -> terminal.id = 'neighbor'
            case Fault.SECOND_TERMINAL -> rows.add(['response.completed', [response: reply(service_tier: 'priority')]])
            case Fault.FOREIGN_ATTEMPT -> options.otherAttempt = true
        }
        def wire = sse(rows)

        when:
        def outcome = replay(prepared, wire, options)

        then:
        verifyAll {
            outcome instanceof CallOutcome.Uncertain
            outcome.evidence().processing() instanceof ObservedProcessing.Unverified
            outcome.evidence().response().isEmpty()
            reported(outcome.evidence().usage(), Dimension.OUTPUT) == null
        }

        where:
        fault << Fault.values()
    }

    private static Map selectedStream(Map options = [:]) {
        scenario(options + [delivery: Delivery.STREAM]) { registration, operation ->
            OpenAi.protocolsWithDefaultServiceTier(registration.model(), registration.endpoint().destination(), operation)
        }
    }

    private static def encode(Map selected) {
        selected.input.plan().projection(selected.operation).encode(selected.input, selected.budget)
    }

    private static Optional<ResponseIdentity> identityOf(Map selected) {
        Optional.of(new ResponseIdentity(new ProviderResponseId(RESPONSE_ID), selected.input.plan().model().identity()))
    }

    private static ObservedProcessing processingOf(Map selected, Evidence evidence) {
        switch (evidence) {
            case Evidence.STANDARD -> new ObservedProcessing.Verified(selected.operation.processing(), TRUSTED_RESPONSE)
            case Evidence.DIFFERENT -> new ObservedProcessing.Mismatch(TRUSTED_RESPONSE)
            case Evidence.UNVERIFIED -> new ObservedProcessing.Unverified()
        }
    }
}
