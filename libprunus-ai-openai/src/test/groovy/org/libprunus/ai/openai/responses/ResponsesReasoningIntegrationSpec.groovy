package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.reasoning.ReasoningEffort
import org.libprunus.ai.request.ReasoningRequest
import org.libprunus.ai.request.SummarySelection
import spock.lang.Specification

class ResponsesReasoningIntegrationSpec extends Specification {
    private static final String FIRST = 'é'
    private static final String SECOND = '🪁'
    private static final int SUMMARY_BYTES = 6
    private static final ReasoningRequest REQUESTED =
        new ReasoningRequest(Optional.of(ReasoningEffort.NONE), SummarySelection.REQUEST)

    def 'requesting a summary emits the registered reasoning options and requests encrypted content for replay'() {
        given:
        def request = prepare(summaries: true, reasoning: REQUESTED).request()

        when:
        def body = new JsonSlurper().parse(request.body().toArray())

        then:
        verifyAll {
            body.reasoning == [effort: 'none', summary: 'auto']
            body.include == ['reasoning.encrypted_content']
        }
    }

    def 'only complete well-formed reasoning fragments within the combined UTF-8 budget yield a summary'() {
        given:
        def limits = ReceptionLimits.builder().recordBytes(BUDGET).observationBytes(budget).build()
        def prepared = prepare(summaries: true, reasoning: REQUESTED, reception: limits)
        def first = [type: 'reasoning', id: 'r-first', status: 'completed', summary: [[type: 'summary_text', text: FIRST]]]
        def second = first + [id: 'r-second', summary: [[type: 'summary_text', text: SECOND]]] + changes
        def wire = JsonOutput.toJson(envelope(output: [first, second, message()]))

        when:
        def decoded = decode(prepared, wire)
        def completion = decoded.outcome()

        then:
        verifyAll {
            decoded.continuation().isEmpty()
            completion.evidence().reasoningSummary() == Optional.ofNullable(expected)
            settledOutput(completion) == new ResponsesCompletion.Answered(new ExecutedAnswer.Candidate(new Answer.Text('One record')))
        }

        where:
        budget            | changes                                        || expected
        SUMMARY_BYTES     | [:]                                            || FIRST + SECOND
        SUMMARY_BYTES - 1 | [:]                                            || null
        0                 | [:]                                            || null
        SUMMARY_BYTES     | [status: 'in_progress']                        || FIRST
        SUMMARY_BYTES     | [summary: [[type: 'other', text: SECOND]]]      || null
        SUMMARY_BYTES     | [summary: [[type: 'summary_text', text: 1]]]   || null
        SUMMARY_BYTES     | [summary: null]                                || FIRST
    }
}
