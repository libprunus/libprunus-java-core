package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.libprunus.ai.identity.ModelIdentity
import org.libprunus.ai.identity.ProviderCallId
import org.libprunus.ai.request.*
import org.libprunus.json.JsonString
import spock.lang.Specification

class ResponsesContinuationIntegrationSpec extends Specification {
    private static final ModelIdentity IDENTITY = scenario().input.plan().model().identity()
    private static final NamedValue ENTRY = new NamedValue('entry', new JsonString('Café'))
    private static final ToolOffer OFFER = new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL)
    private static final String PROTECTED_ITEM = '{ "id":"analysis", "type":"reasoning", "summary":[], "encrypted_content":"protected" }'
    private static final Map REASONING = new JsonSlurper().parseText(PROTECTED_ITEM) as Map
    private static final Map COMMENT = message('Checking') + [phase:'commentary']
    private static final String OUTPUT_ITEM = '{"type":"function_call_output","call_id":"%s","output":"{}"}'

    private final CommittedHistory.Issuer issuer = historyIssuer()

    private static Map functionCall(String item, String id) {
        [id:item, type:'function_call', status:'completed', name:'lookup', call_id:id, arguments:'{"tag":"blue"}']
    }

    private static Map parse(prepared) {
        new JsonSlurper().parse(prepared.request().body().toArray()) as Map
    }

    private static String callItem(String id, String item = 'call-' + id) {
        JsonOutput.toJson(functionCall(item, id))
    }

    private static String outputItem(String id) { String.format(OUTPUT_ITEM, id) }

    private CommittedHistory commit(CommittedHistory prior, String sequence, int results = 0) {
        issuer.append(prior, IDENTITY, bytes(sequence), results)
    }

    private Object continuation(CommittedHistory history) {
        prepare(offer:OFFER, turn:[ENTRY], history:history, replay:issuer.replay(history, IDENTITY))
    }

    private CommittedHistory committedSelection(List<ToolResult> results) {
        def original = prepare(offer:OFFER, turn:[ENTRY])
        def output = [REASONING, functionCall('a', 'first'), COMMENT, functionCall('b', 'second')]
        def response = envelope(output:output)
        def wire = JsonOutput.toJson(response).replace(JsonOutput.toJson(response.output.first()), PROTECTED_ITEM)
        assert wire.contains(PROTECTED_ITEM)
        def decoded = decode(original, wire)
        def sequence = decoded.continuation().orElseThrow().sequence(results).orElseThrow()
        issuer.append(CommittedHistory.empty(), IDENTITY, sequence, results.size())
    }

    def "a continuation replays the assistant text, parallel calls and paired outputs in their original order between the original and current turns"() {
        given:
        def history = committedSelection([
            new ToolResult.Output(new ProviderCallId('first'), json([tag:'red'])),
            new ToolResult.Output(new ProviderCallId('second'), json([tag:'blue']))])

        when:
        def prepared = continuation(history)
        def body = parse(prepared)

        then:
        verifyAll {
            new String(prepared.request().body().toArray(), 'UTF-8').contains(PROTECTED_ITEM)
            body.input.size() == 9
            body.input.take(2)*.role == ['developer', 'user']
            body.input[1].content == [[type:'input_text', text:'{"name":"entry","value":"Café"}']]
            body.input.last() == body.input[1]
            body.input.drop(2).dropRight(1) == [
                REASONING, functionCall('a', 'first'), COMMENT, functionCall('b', 'second'),
                [type:'function_call_output', call_id:'first', output:'{"tag":"red"}'],
                [type:'function_call_output', call_id:'second', output:'{"tag":"blue"}']]
        }
    }

    def "a committed closed error is replayed as the producer's error beside a normal output"() {
        given:
        def history = committedSelection([
            new ToolResult.Output(new ProviderCallId('first'), json([tag:'red'])),
            new ToolResult.ClosedError(new ProviderCallId('second'), new ToolError('store closed'))])

        when:
        def body = parse(continuation(history))

        then:
        verifyAll {
            body.input.drop(6).dropRight(1)*.call_id == ['first', 'second']
            body.input.drop(6).dropRight(1)*.output == ['{"tag":"red"}', '{"error":"store closed"}']
            body.input.count { it.type == 'function_call' } == 2
        }
    }

    def "an unanswered history leaves the request without any replayed item"() {
        when:
        def body = parse(prepare(offer:OFFER, turn:[ENTRY]))

        then:
        verifyAll {
            body.input*.role == ['developer', 'user']
            !body.input.any { it.containsKey('type') }
        }
    }

    private CommittedHistory committedCall(CommittedHistory prior, String id) {
        def prepared = prepare(offer:OFFER, history:prior, replay:issuer.replay(prior, IDENTITY))
        def response = envelope(output:[functionCall('call-' + id, id)])
        def decoded = decode(prepared, JsonOutput.toJson(response))
        def results = [new ToolResult.Output(new ProviderCallId(id), json([tag:'red']))]
        def sequence = decoded.continuation().orElseThrow().sequence(results).orElseThrow()
        issuer.append(prior, IDENTITY, sequence, results.size())
    }

    def "two committed turns are replayed in commit order with each pair kept inside its own turn"() {
        given:
        def first = committedCall(CommittedHistory.empty(), 'one')
        def history = committedCall(first, 'two')

        when:
        def body = parse(continuation(history))

        then:
        body.input*.call_id == [null, 'one', 'one', 'two', 'two', null]
    }

    def "a tampered turn refuses the whole request when #defect"() {
        given:
        def history = commit(CommittedHistory.empty(), sequence)
        def prepared

        when:
        prepared = continuation(history)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Invalid Responses history'
            prepared == null
        }

        where:
        defect                      | sequence
        'outputs are reversed'      | "[${callItem('first')},${callItem('second')},${outputItem('second')},${outputItem('first')}]"
        'an output is missing'      | "[${callItem('first')},${callItem('second')},${outputItem('first')}]"
        'an output is foreign'      | "[${callItem('first')},${outputItem('foreign')}]"
        'an output has no call'     | "[${outputItem('first')}]"
        'a call follows an output'   | "[${callItem('first')},${outputItem('first')},${callItem('second')}]"
        'a call repeats its ID'     | "[${callItem('first')},${callItem('first', 'another')},${outputItem('first')},${outputItem('first')}]"
        'an item has an extra name' | "[${JsonOutput.toJson(functionCall('a', 'first') + [extra:'x'])},${outputItem('first')}]"
        'an item is unknown'        | '[{"type":"unknown","id":"x"}]'
        'the turn is empty'         | '[]'
        'the turn is not an array'  | '{"role":"assistant","content":"x"}'
        'the turn is not JSON'      | '[{'
    }

    def "a call ID repeated by a later turn refuses the whole request"() {
        given:
        def first = commit(CommittedHistory.empty(), "[${callItem('one')},${outputItem('one')}]", 1)
        def history = commit(first, "[${callItem('one', 'another')},${outputItem('one')}]", 1)
        def prepared

        when:
        prepared = continuation(history)

        then:
        thrown(IllegalArgumentException)
        prepared == null
    }
}
