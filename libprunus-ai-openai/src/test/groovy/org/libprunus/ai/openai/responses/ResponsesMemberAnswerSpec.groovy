package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.RECEPTION
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json

import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.ExecutedRefusal
import org.libprunus.ai.outcome.OutputProblem
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.wire.JsonRecordReader
import org.libprunus.json.JsonBoolean
import spock.lang.Specification

class ResponsesMemberAnswerSpec extends Specification {
    private static final TAG_SCHEMA = json([type: 'object', properties: [tag: [type: 'string']], required: ['tag']])
    private static final COMPLETED = ResponsesWireKinds.Status.COMPLETED

    private static Map message(List parts, Map overrides = [:]) {
        [type: 'message', role: 'assistant', status: 'completed', content: parts] + overrides
    }

    private static ExecutedAnswer read(Map response, AnswerFormat format = new AnswerFormat.Text(),
                                       ResponsesWireKinds.Status status = COMPLETED) {
        ResponsesMemberAnswer.read(json(response), status, format, JsonRecordReader.open(RECEPTION))
    }

    def "a member still in progress cannot produce a candidate from its output"() {
        when:
        def answer = read([output: [message([[type: 'output_text', text: 'partial']])]],
            new AnswerFormat.Text(), ResponsesWireKinds.Status.IN_PROGRESS)

        then:
        answer == new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
    }

    def "an incomplete member is invalid as incomplete and its output is never read"() {
        when:
        def answer = read([output: [message([[type: 'output_text', text: 'partial']])]], new AnswerFormat.Text(), ResponsesWireKinds.Status.INCOMPLETE)

        then:
        answer == new ExecutedAnswer.Invalid(OutputProblem.INCOMPLETE)
    }

    def "a member without an output array is invalid"() {
        when:
        def answer = read(response)

        then:
        answer == new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)

        where:
        response << [[:], [output: 'text'], [output: [type: 'message']]]
    }

    def "reasoning items are skipped and the assistant message text is the candidate"() {
        when:
        def answer = read([output: [[type: 'reasoning'], message([[type: 'output_text', text: 'Hello, '], [type: 'output_text', text: 'world']])]])

        then:
        answer == new ExecutedAnswer.Candidate(new Answer.Text('Hello, world'))
    }

    def "an output item that is not a completed assistant message with a content array is invalid"() {
        when:
        def answer = read([output: [item]])

        then:
        answer == new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)

        where:
        item << [
            [type: 'function_call'],
            [role: 'assistant'],
            message([[type: 'output_text', text: 'x']], [role: 'user']),
            message([[type: 'output_text', text: 'x']], [role: null]),
            message([[type: 'output_text', text: 'x']], [status: 'incomplete']),
            message([[type: 'output_text', text: 'x']], [status: null]),
            message([[type: 'output_text', text: 'x']], [content: 'x']),
        ]
    }

    def "a content part that is neither text nor refusal with a string payload is invalid"() {
        when:
        def answer = read([output: [message([[type: 'output_text', text: 'kept'], part])]])

        then:
        answer == new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)

        where:
        part << [
            [type: 'output_text'],
            [type: 'output_text', text: 5],
            [type: 'refusal'],
            [type: 'refusal', refusal: 5],
            [type: 'output_image'],
            [text: 'x'],
        ]
    }

    def "a refusal part without any text is a provider refusal and not a candidate"() {
        when:
        def answer = read([output: [message([[type: 'refusal', refusal: 'cannot help']])]])

        then:
        answer == new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL)
    }

    def "a refusal mixed with answer text is invalid rather than a refusal or a candidate"() {
        when:
        def answer = read([output: [message(parts)]])

        then:
        answer == new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)

        where:
        parts << [
            [[type: 'output_text', text: 'partial'], [type: 'refusal', refusal: 'no']],
            [[type: 'refusal', refusal: 'no'], [type: 'output_text', text: 'partial']],
        ]
    }

    def "a member that carries no text at all is invalid"() {
        when:
        def answer = read(response)

        then:
        answer == new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)

        where:
        response << [[output: []], [output: [[type: 'reasoning']]], [output: [message([])]], [output: [message([[type: 'output_text', text: '']])]]]
    }

    def "plain text format accepts any non-empty text including text that is not JSON"() {
        when:
        def answer = read([output: [message([[type: 'output_text', text: 'not { json']])]])

        then:
        answer == new ExecutedAnswer.Candidate(new Answer.Text('not { json'))
    }

    def "JSON object format accepts only text that parses to an object"() {
        when:
        def answer = read([output: [message([[type: 'output_text', text: text]])]], new AnswerFormat.JsonObject())

        then:
        answer == expected

        where:
        text            || expected
        '{"a":1}'       || new ExecutedAnswer.Candidate(new Answer.Text('{"a":1}'))
        '[1]'           || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        '"text"'        || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        'not json'      || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        '{"a":1} extra' || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        '{"a":"' + 'a' * RECEPTION.recordBytes() + '"}' || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
    }

    def "typed JSON formats accept only text whose parsed value satisfies the object schema"() {
        when:
        def answer = read([output: [message([[type: 'output_text', text: text]])]], format)

        then:
        answer == expected

        where:
        format                                                           | text                || expected
        new AnswerFormat.JsonText(TAG_SCHEMA)                            | '{"tag":"a"}'       || new ExecutedAnswer.Candidate(new Answer.Text('{"tag":"a"}'))
        new AnswerFormat.JsonText(TAG_SCHEMA)                            | '{"tag":1}'         || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        new AnswerFormat.JsonText(TAG_SCHEMA)                            | '{}'                || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        new AnswerFormat.JsonText(TAG_SCHEMA)                            | 'not json'          || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        new AnswerFormat.JsonText(JsonBoolean.TRUE)                      | '{"tag":"a"}'       || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        new AnswerFormat.JsonSchema(TAG_SCHEMA, Strictness.STRICT)       | '{"tag":"a"}'       || new ExecutedAnswer.Candidate(new Answer.Text('{"tag":"a"}'))
        new AnswerFormat.JsonSchema(TAG_SCHEMA, Strictness.STRICT)       | '{"tag":1}'         || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        new AnswerFormat.JsonSchema(TAG_SCHEMA, Strictness.STRICT)       | 'not json'          || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
        new AnswerFormat.JsonSchema(JsonBoolean.TRUE, Strictness.STRICT) | '{"tag":"a"}'       || new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
    }
}
