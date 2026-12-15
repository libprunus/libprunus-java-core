package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonOutput
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.ExecutedRefusal
import org.libprunus.ai.outcome.OutputProblem
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.usage.Dimension
import spock.lang.Specification

class ResponsesCompletionIntegrationSpec extends Specification {
    private enum OutputCase {
        TWO_TEXT_PARTS,
        REFUSAL,
        REFUSAL_WITH_TEXT,
        REFUSAL_WITH_CALL,
        CONTENT_ABSENT,
        CONTENT_KIND_UNKNOWN,
        TEXT_PART_WITHOUT_TEXT,
        REFUSAL_WITHOUT_TEXT,
        MESSAGE_PENDING,
        FOREIGN_ROLE,
        DUPLICATE_ITEM,
        EMPTY_ITEM_ID,
        TYPE_ABSENT,
        ITEM_KIND_UNKNOWN,
        FUNCTION_OUTPUT_ITEM,
        EMPTY_OUTPUT
    }

    def 'a trusted completion settles the whole output without losing usage or releasing partial content'() {
        given:
        def prepared = prepare(offer: new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE))
        def wire = JsonOutput.toJson(envelope(output: items(scenario), usage: [output_tokens: 7]))

        when:
        def completion = replay(prepared, wire)

        then:
        verifyAll {
            settledOutput(completion) == new ResponsesCompletion.Answered(expected)
            completion.evidence().usage().quantity(Dimension.OUTPUT).value() == 7
            completion.evidence().answerCitations().empty
            completion.evidence().reasoningSummary().empty
        }

        where:
        scenario                        || expected
        OutputCase.TWO_TEXT_PARTS       || new ExecutedAnswer.Candidate(new Answer.Text('North kite'))
        OutputCase.REFUSAL              || new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL)
        OutputCase.REFUSAL_WITH_TEXT    || new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL)
        OutputCase.REFUSAL_WITH_CALL    || new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL)
        OutputCase.CONTENT_ABSENT      || invalidOutput()
        OutputCase.CONTENT_KIND_UNKNOWN || invalidOutput()
        OutputCase.TEXT_PART_WITHOUT_TEXT || invalidOutput()
        OutputCase.REFUSAL_WITHOUT_TEXT || invalidOutput()
        OutputCase.MESSAGE_PENDING     || invalidOutput()
        OutputCase.FOREIGN_ROLE        || invalidOutput()
        OutputCase.DUPLICATE_ITEM      || invalidOutput()
        OutputCase.EMPTY_ITEM_ID       || invalidOutput()
        OutputCase.TYPE_ABSENT         || invalidOutput()
        OutputCase.ITEM_KIND_UNKNOWN   || invalidOutput()
        OutputCase.FUNCTION_OUTPUT_ITEM || invalidOutput()
        OutputCase.EMPTY_OUTPUT        || invalidOutput()
    }

    def 'a completed answer must satisfy the exact frozen answer shape before it becomes a candidate'() {
        given:
        def prepared = prepare(format: format)
        def wire = JsonOutput.toJson(envelope(output: [message(text)], usage: [output_tokens: 3]))

        when:
        def completion = replay(prepared, wire)

        then:
        verifyAll {
            settledOutput(completion) == new ResponsesCompletion.Answered(
                accepted ? new ExecutedAnswer.Candidate(new Answer.Text(text)) : invalidOutput())
            completion.evidence().usage().quantity(Dimension.OUTPUT).value() == 3
            completion.evidence().answerCitations().empty
        }

        where:
        format                                                          | text                 || accepted
        new AnswerFormat.JsonObject()                                  | '{"tag":"red"}'      || true
        new AnswerFormat.JsonObject()                                  | '["red"]'            || false
        new AnswerFormat.JsonObject()                                  | '{"tag":'            || false
        new AnswerFormat.JsonText(tool().inputSchema())                | '{"tag":"red"}'      || true
        new AnswerFormat.JsonText(tool().inputSchema())                | '{"tag":17}'         || false
        new AnswerFormat.JsonSchema(tool().inputSchema(), Strictness.STRICT) | '{"tag":"red"}' || true
        new AnswerFormat.JsonSchema(tool().inputSchema(), Strictness.STRICT) | '{"tag":"red","extra":true}' || false
        new AnswerFormat.JsonSchema(tool().inputSchema(), Strictness.STRICT) | '{"tag":"red","tag":"blue"}' || false
    }

    def 'two otherwise valid calls cannot publish a selection under a single-choice offer'() {
        given:
        def prepared = prepare(offer: new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE))
        def wire = JsonOutput.toJson(envelope(output: [function('first'), function('second')]))

        when:
        def completion = replay(prepared, wire)

        then:
        settledOutput(completion) == new ResponsesCompletion.Answered(new ExecutedAnswer.Invalid(OutputProblem.TOOL_SELECTION_INVALID))
        completion.evidence().answerCitations().empty
    }

    private static List items(OutputCase scenario) {
        def text = message('North ')
        def tail = outputText('kite')
        def refusal = [type: 'refusal', refusal: 'Unable to provide an answer']
        switch (scenario) {
            case OutputCase.TWO_TEXT_PARTS -> [text + [content: text.content + tail]]
            case OutputCase.REFUSAL -> [text + [content: [refusal]]]
            case OutputCase.REFUSAL_WITH_TEXT -> [text + [content: text.content + refusal]]
            case OutputCase.REFUSAL_WITH_CALL -> [text + [content: [refusal]], function('first')]
            case OutputCase.CONTENT_ABSENT -> [text + [content: null]]
            case OutputCase.CONTENT_KIND_UNKNOWN -> [text + [content: text.content + [type: 'broken', text: 'kite']]]
            case OutputCase.TEXT_PART_WITHOUT_TEXT -> [text + [content: text.content + [type: 'output_text']]]
            case OutputCase.REFUSAL_WITHOUT_TEXT -> [text + [content: [[type: 'refusal', refusal: false]]]]
            case OutputCase.MESSAGE_PENDING -> [text + [status: 'in_progress']]
            case OutputCase.FOREIGN_ROLE -> [text + [role: 'user']]
            case OutputCase.DUPLICATE_ITEM -> [text, message('kite')]
            case OutputCase.EMPTY_ITEM_ID -> [text + [id: ' ']]
            case OutputCase.TYPE_ABSENT -> [text + [type: null]]
            case OutputCase.ITEM_KIND_UNKNOWN -> [text + [type: 'broken']]
            case OutputCase.FUNCTION_OUTPUT_ITEM -> [text, [id: 'tool-result', type: 'function_call_output']]
            case OutputCase.EMPTY_OUTPUT -> []
        }
    }

    private static Map function(String id) {
        [id: id, type: 'function_call', status: 'completed', name: 'lookup', call_id: id, arguments: '{"tag":"red"}']
    }

    private static ExecutedAnswer.Invalid invalidOutput() {
        new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
    }
}
