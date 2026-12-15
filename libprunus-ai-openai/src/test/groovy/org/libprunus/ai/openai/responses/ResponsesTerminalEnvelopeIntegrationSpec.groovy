package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonOutput
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.OutputProblem
import org.libprunus.ai.usage.Dimension
import spock.lang.Specification

class ResponsesTerminalEnvelopeIntegrationSpec extends Specification {
    def 'a response media type accepts only the registered representation and UTF-8 parameter'() {
        given:
        def prepared = prepare()
        def wire = JsonOutput.toJson(envelope())

        when:
        def completion = replay(prepared, wire, [media: media])

        then:
        (settled(completion) ? settledOutput(completion) : null) == (accepted ? candidate() : null)

        where:
        media                                     || accepted
        'application/json'                        || true
        'Application/JSON; Charset=UTF-8'          || true
        'application/json; charset=UTF-16'         || false
        'application/json; charset=UTF-8; q=1'     || false
        'application/json;'                       || false
    }

    def 'a contradictory or incomplete terminal envelope delivers neither output nor usage'() {
        given:
        def prepared = prepare()
        def wire = JsonOutput.toJson(envelope([usage: [output_tokens: 5]] + changes))

        when:
        def completion = replay(prepared, wire)

        then:
        verifyAll {
            (settled(completion) ? settledOutput(completion) : null) == expected
            (settled(completion) ? completion.evidence().usage().quantity(Dimension.OUTPUT).value() : null) ==
                (expected == null ? null : 5L)
        }

        where:
        changes                                                                  || expected
        [error: null, incomplete_details: null]                                || candidate()
        [status: 'incomplete', incomplete_details: [reason: 'content_filter']]  || new ResponsesCompletion.Answered(new ExecutedAnswer.Invalid(OutputProblem.INCOMPLETE))
        [status: 'incomplete', incomplete_details: [reason: 'other']]            || null
        [status: 'incomplete', incomplete_details: null]                         || null
        [incomplete_details: [reason: 'max_output_tokens']]                      || null
        [error: [code: 'refused']]                                                || null
        [output: null]                                                            || null
        [object: 'list']                                                           || null
        [id: null]                                                                || null
        [id: ' ']                                                                 || null
        [status: null]                                                            || null
    }

    def 'a terminal event must agree with the response identity and the SSE envelope'() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM)
        def opened = event(0, 'response.created', [response: envelope(status: 'in_progress', output: [])])

        when:
        def completion = replay(prepared, opened + terminal)

        then:
        (settled(completion) ? settledOutput(completion) : null) == (accepted ? candidate() : null)

        where:
        terminal                                                                                        || accepted
        'event: response.completed\n' + event(1, 'response.completed', [response: envelope()])           || true
        'event: response.incomplete\n' + event(1, 'response.completed', [response: envelope()])         || false
        event(1, 'response.completed', [response: envelope(id: 'foreign')])                             || false
        event(1, 'response.completed', [response_id: 'foreign', response: envelope()])                  || false
        event(1, 'response.completed', [response: null])                                                 || false
        event(-1, 'response.completed', [response: envelope()])                                          || false
        event(1, 'response.completed', [response: envelope(), sequence_number: '1'])                     || false
        event(1, 'response.completed', [response: envelope(), sequence_number: 9223372036854775808G])     || false
        event(1, 'response.completed', [response: envelope()]) + event(2, 'response.in_progress', [:])    || false
    }

    private static ResponsesCompletion.Answered candidate() {
        new ResponsesCompletion.Answered(new ExecutedAnswer.Candidate(new Answer.Text(ResponsesPeerReplies.ANSWER_TEXT)))
    }
}
