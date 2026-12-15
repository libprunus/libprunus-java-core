package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonOutput
import org.libprunus.ai.identity.ProviderCallId
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.OutputProblem
import org.libprunus.ai.outcome.ToolChoice
import org.libprunus.ai.protocol.SingleCallDecoder.Invocation
import org.libprunus.ai.request.*
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ResponsesToolResultsSpec extends Specification {
    private static Map functionCall(String item, String id, Map overrides = [:]) {
        [id:item, type:'function_call', status:'completed', name:'lookup', call_id:id, arguments:'{"tag":"blue"}'] + overrides
    }

    def "one broken choice invalidates all references in an otherwise valid ordered selection"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))
        def wire = JsonOutput.toJson(envelope(output:[functionCall('a', 'first'), functionCall('b', 'second', broken)]))

        when:
        def result = replay(prepared, wire)

        then:
        settledOutput(result) == new ResponsesCompletion.Answered(new ExecutedAnswer.Invalid(OutputProblem.TOOL_SELECTION_INVALID))

        where:
        broken << [[name:'absent'], [call_id:null], [call_id:'first'], [arguments:'{"tag":2}'], [namespace:'other'], [status:'in_progress'], [status:null]]
    }

    private static List parsed(Optional bytes) {
        new groovy.json.JsonSlurper().parse(bytes.orElseThrow().toArray()) as List
    }

    private static Object selectionOf(prepared, Map... calls) {
        def decoded = decode(prepared, JsonOutput.toJson(envelope(output:calls.toList())))
        assert settledOutput(decoded.outcome()) instanceof ResponsesCompletion.Selected
        decoded.continuation().orElseThrow()
    }

    def "a completed selection replays its assistant text, calls and full ordered group of schema-valid results with original call IDs"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))
        def first = functionCall('a', 'first')
        first.remove('status')
        def wire = JsonOutput.toJson(envelope(output:[first, message('Checking'), functionCall('b', 'second')]))
        def decoded = decode(prepared, wire)
        def selection = decoded.continuation().orElseThrow()

        when:
        def sequence = selection.sequence([
            new ToolResult.Output(new ProviderCallId('first'), json([tag:'red'])),
            new ToolResult.Output(new ProviderCallId('second'), json([tag:'blue']))])

        then:
        verifyAll {
            settledOutput(decoded.outcome()).accompanyingText() == 'Checking'
            parsed(sequence) == [
                first, message('Checking'), functionCall('b', 'second'),
                [type:'function_call_output', call_id:'first', output:'{"tag":"red"}'],
                [type:'function_call_output', call_id:'second', output:'{"tag":"blue"}']]
        }
    }

    def "a selection without accompanying text replays no assistant item"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))
        def selection = selectionOf(prepared, functionCall('a', 'first'))

        when:
        def sequence = selection.sequence([new ToolResult.Output(new ProviderCallId('first'), json([tag:'red']))])

        then:
        parsed(sequence)*.type == ['function_call', 'function_call_output']
    }

    def "a wrong order, count, foreign call or output schema refuses the entire result group"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))
        def selection = selectionOf(prepared, functionCall('a', 'first'), functionCall('b', 'second'))
        def results = rows.collect { new ToolResult.Output(new ProviderCallId(it[0]), json(it[1])) }

        when:
        def sequence = selection.sequence(results)

        then:
        sequence == Optional.empty()

        where:
        rows << [
            [['second', [tag:'red']], ['first', [tag:'blue']]],
            [['first', [tag:'red']]],
            [['first', [tag:'red']], ['second', [tag:'blue']], ['first', [tag:'blue']]],
            [['first', [tag:'red']], ['foreign', [tag:'blue']]],
            [['first', [tag:'red']], ['second', [other:'blue']]]
        ]
    }

    def "a closed error is checked against its own contract and not against the tool output schema"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))
        def selection = selectionOf(prepared, functionCall('a', 'first'), functionCall('b', 'second'))

        when:
        def sequence = selection.sequence([
            new ToolResult.Output(new ProviderCallId('first'), json([tag:'red'])),
            new ToolResult.ClosedError(new ProviderCallId('second'), new ToolError('store closed'))])

        then:
        parsed(sequence).drop(2) == [
            [type:'function_call_output', call_id:'first', output:'{"tag":"red"}'],
            [type:'function_call_output', call_id:'second', output:'{"error":"store closed"}']]
    }

    def "an output that merely resembles an error is still checked as an output"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))
        def selection = selectionOf(prepared, functionCall('a', 'first'))

        when:
        def sequence = selection.sequence([new ToolResult.Output(new ProviderCallId('first'), json([error:'store closed']))])

        then:
        sequence == Optional.empty()
    }

    def "a closed error for a foreign call refuses the group"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))
        def selection = selectionOf(prepared, functionCall('a', 'first'))

        when:
        def sequence = selection.sequence([new ToolResult.ClosedError(new ProviderCallId('foreign'), new ToolError('store closed'))])

        then:
        sequence == Optional.empty()
    }

    def "an answer replays its complete assistant message and refuses any tool result"() {
        given:
        def prepared = prepare()
        def response = envelope()
        def answer = decode(prepared, JsonOutput.toJson(response)).continuation().orElseThrow()

        when:
        def sequence = answer.sequence(results)

        then:
        verifyAll {
            (sequence == Optional.empty()) == refused
            refused || parsed(sequence) == [message(ResponsesPeerReplies.ANSWER_TEXT)]
        }

        where:
        results                                                                           || refused
        []                                                                                || false
        [new ToolResult.Output(new ProviderCallId('first'), json([tag:'red']))]           || true
    }

    def "an answer that is not a text candidate replays nothing"() {
        given:
        def prepared = prepare()
        def answered = new ResponsesCompletion.Answered(answer)

        when:
        def sequence = retainCompletion(prepared, answered, [message()]).flatMap { it.sequence([]) }

        then:
        sequence == Optional.empty()

        where:
        answer << [new ExecutedAnswer.Invalid(OutputProblem.TOOL_SELECTION_INVALID), new ExecutedAnswer.Candidate(new Answer.Ranking([]))]
    }

    def "a selection without any choice refuses the empty result group"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))

        when:
        def sequence = retainCompletion(prepared, new ResponsesCompletion.Selected([], ''), [message()]).flatMap { it.sequence([]) }

        then:
        sequence == Optional.empty()
    }

    def "a choice of a tool that was never offered refuses the group even when its call and result agree"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL))
        def foreign = new ToolReference('other', Bytes.copyOf(new byte[32]))
        def choice = new ToolChoice(foreign, new ProviderCallId('first'), json([tag:'blue']))
        def selection = new ResponsesCompletion.Selected([choice], '')
        def parts = [functionCall('a', 'first', [name:'other'])]
        def results = [new ToolResult.Output(choice.call(), json([tag:'red']))]

        when:
        def sequence = retainCompletion(prepared, selection, parts, [new Invocation.Accepted(choice)]).flatMap { it.sequence(results) }

        then:
        sequence == Optional.empty()
    }

    def "an offered tool whose output schema is not an object schema accepts no output"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool(outputSchema:json(true))], ToolSelectionMode.PARALLEL))
        def selection = selectionOf(prepared, functionCall('a', 'first'))

        when:
        def sequence = selection.sequence([new ToolResult.Output(new ProviderCallId('first'), json([tag:'red']))])

        then:
        sequence == Optional.empty()
    }

    private static final Map NESTED_OUTPUT = [type:'object', additionalProperties:false, required:['outer', 'tag'], properties:[
        outer:[type:'object', additionalProperties:false, required:['tag', 'id'], properties:[tag:[type:'string'], id:[type:'integer']]],
        tag:[type:'string']]]

    def "a result is replayed only when every required name is present in its own object scope"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool(outputSchema:json(NESTED_OUTPUT))], ToolSelectionMode.PARALLEL))
        def selection = selectionOf(prepared, functionCall('a', 'first'))

        when:
        def sequence = selection.sequence([new ToolResult.Output(new ProviderCallId('first'), json(value))])

        then:
        parsed(sequence).collect { it.call_id } == ['first', 'first']

        where:
        value << [[outer:[tag:'a', id:1], tag:'b'], [tag:'b', outer:[id:1, tag:'a']]]
    }

    def "a result missing a required name in the outer or the nested scope refuses the whole group"() {
        given:
        def prepared = prepare(offer:new ToolOffer.Offered([tool(outputSchema:json(NESTED_OUTPUT))], ToolSelectionMode.PARALLEL))
        def selection = selectionOf(prepared, functionCall('a', 'first'))

        when:
        def sequence = selection.sequence([new ToolResult.Output(new ProviderCallId('first'), json(value))])

        then:
        sequence == Optional.empty()

        where:
        value << [[outer:[tag:'a'], tag:'b'], [outer:[tag:'a', id:1]], [outer:[id:1], tag:'b']]
    }
}
