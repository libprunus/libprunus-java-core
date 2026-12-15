package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.bytes
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.message

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.libprunus.json.JsonWriter
import spock.lang.Specification

class ResponsesHistorySpec extends Specification {
    private static final int MAXIMUM_ITEM_BYTES = 1024

    private static Map assistant(String text = 'Done') { message(text) + [id:'message-' + text] }

    private static Map functionCall(String id, Map overrides = [:]) {
        [id:'call-' + id, type:'function_call', call_id:id, name:'lookup', arguments:'{"tag":"blue"}'] + overrides
    }

    private static Map output(String id, Map overrides = [:]) {
        [type:'function_call_output', call_id:id, output:'{"tag":"red"}'] + overrides
    }

    private static def turn(List items) { bytes(JsonOutput.toJson(items)) }

    private static List canonicalItems(List items) {
        items.collect { item ->
            def written = JsonWriter.canonical(item, MAXIMUM_ITEM_BYTES, org.libprunus.json.JsonOutput.bytes(MAXIMUM_ITEM_BYTES))
            new JsonSlurper().parse(written.utf8().toArray()) as Map
        }
    }

    def "committed turns are replayed in committed order, the latest turn apart from the earlier ones, with every call answered in call order"() {
        given:
        def turns = [
            turn([assistant()]),
            turn([assistant('Checking'), functionCall('first'), functionCall('second'), output('first'), output('second')]),
            turn([functionCall('third'), output('third')])]

        when:
        def replay = ResponsesHistory.replay(turns)

        then:
        verifyAll {
            canonicalItems(replay.earlier()) == [
                assistant(),
                assistant('Checking'), functionCall('first'), functionCall('second'), output('first'), output('second')]
            canonicalItems(replay.latest()) == [functionCall('third'), output('third')]
        }
    }

    def "no committed turn yields no item"() {
        when:
        def replay = ResponsesHistory.replay([])

        then:
        verifyAll {
            replay.earlier() == []
            replay.latest() == []
        }
    }

    def "a turn that is not one complete assistant, call and output sequence is refused as a whole"() {
        when:
        ResponsesHistory.replay(turns)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid Responses history'

        where:
        turns << [
            [turn([1])],
            [turn([[]])],
            [turn([])],
            [turn([assistant(), assistant()])],
            [turn([functionCall('first'), assistant() + [phase:'unrecognized'], output('first')])],
            [turn([functionCall('first'), output('first'), assistant()])],
            [turn([assistant() + [content:1]])],
            [turn([assistant() + [role:'user']])],
            [turn([[type:'message']])],
            [turn([functionCall('first')])],
            [turn([functionCall('first'), output('first'), functionCall('second')])],
            [turn([functionCall(' '), output(' ')])],
            [turn([functionCall('first', [call_id:null]), output('first')])],
            [turn([functionCall('first', [arguments:1]), output('first')])],
            [turn([functionCall('first', [name:null]), output('first')])],
            [turn([functionCall('first'), functionCall('second', [extra:'x']), output('first'), output('second')])],
            [turn([[type:'function_call', call_id:'first', name:'lookup', unexpected:'x']])],
            [turn([output('first')])],
            [turn([functionCall('first'), functionCall('second'), output('second'), output('first')])],
            [turn([functionCall('first'), output('first', [output:2])])],
            [turn([functionCall('first'), output('first', [extra:'x'])])],
            [turn([functionCall('first'), output('first'), output('first')])],
            [turn([functionCall('first'), output('first')]), turn([functionCall('first', [id:'other']), output('first')])],
            [turn([functionCall('first'), functionCall('first', [id:'other']), output('first'), output('first')])]
        ]
    }

    def "a stored turn that is not a single JSON array is refused"() {
        when:
        ResponsesHistory.replay([bytes(text)])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid Responses history'

        where:
        text << ['{"role":"assistant","content":"Done"}', '"text"', '[{"role":"assistant","content":"Done"}] []', '[{"role":"assistant"']
    }

    def "a call item that repeats a member name in place of another is refused"() {
        when:
        ResponsesHistory.replay([bytes('[{"id":"a","type":"function_call","call_id":"first","call_id":"first","name":"lookup"},{"type":"function_call_output","call_id":"first","output":"{}"}]')])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid Responses history'
    }
}
