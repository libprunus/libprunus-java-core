package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.USAGE
import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.body
import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.openIn
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.COUNT_PATH
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.CREATE_PATH
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.countOf
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.BUDGET
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.envelope
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.event
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.message
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.outputText
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.tool
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.functionCall as providerCall

import org.libprunus.ai.client.CallResult
import org.libprunus.ai.client.HistoryCommit
import org.libprunus.ai.client.HistoryCommitRequest
import org.libprunus.ai.client.HistoryRefusal
import org.libprunus.ai.client.HistoryRestoration
import org.libprunus.ai.client.Preparation
import org.libprunus.ai.client.PreparationProblem
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ProviderCallId
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.InputTokenCountOutcome
import org.libprunus.ai.outcome.OutputProblem
import org.libprunus.ai.protocol.SingleCallDecoder.End
import org.libprunus.ai.protocol.SingleCallDecoder.Invocation
import org.libprunus.ai.request.CommittedHistory
import org.libprunus.ai.request.NamedValue
import org.libprunus.ai.request.ToolError
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolResult
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.json.JsonNumber
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import spock.lang.Specification

class ToolResultContinuationIntegrationSpec extends Specification {
    private static final ToolOffer OFFER = new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL)
    private static final NamedValue ENTRY = new NamedValue('entry', new JsonString('Café'))
    private static final NamedValue COMMON = new NamedValue('common', new JsonString('Shared'))
    private static final ProviderCallId FIRST = new ProviderCallId('first')
    private static final ProviderCallId SECOND = new ProviderCallId('second')
    private static final ProviderCallId THIRD = new ProviderCallId('third')
    private static final ProviderCallId FOURTH = new ProviderCallId('fourth')
    private static final String CALL_ARGUMENTS = '{"tag":"blue"}'
    private static final String RED_OUTPUT = '{"tag":"red"}'
    private static final String BLUE_OUTPUT = '{"tag":"blue"}'
    private static final String CLOSED_ERROR_OUTPUT = '{"error":"store closed"}'
    private static final Map INSTRUCTION_ITEM = [role: 'developer', content: [[type: 'input_text', text: 'Use the catalog.']]]
    private static final Map TURN_ITEM = [role: 'user', content: [[type: 'input_text', text: '{"name":"entry","value":"Café"}']]]
    private static final Map COMMON_ITEM = [role: 'user', content: [[type: 'input_text', text: '{"name":"common","value":"Shared"}']]]

    private enum Defect {
        SWAPPED(Delivery.SINGLE, PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS, ['second', 'first'], ''),
        MISSING(Delivery.SINGLE, PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS, ['first'], ''),
        FOREIGN_CALL(Delivery.SINGLE, PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS, ['first', 'foreign'], ''),
        WRONG_SCHEMA(Delivery.SINGLE, PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS, ['first', 'second'], 'first'),
        OTHER_EXCHANGE(Delivery.SINGLE, PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.REQUEST, ['first', 'second'], ''),
        UNFINISHED_PREVIEW(Delivery.STREAM, PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.REQUEST, ['first', 'second'], '')

        final Delivery delivery
        final PreparationProblem problem
        final HistoryRefusal reason
        final List<String> callIds
        final String brokenOutputFor

        Defect(Delivery delivery, PreparationProblem problem, HistoryRefusal reason, List<String> callIds, String brokenOutputFor) {
            this.delivery = delivery
            this.problem = problem
            this.reason = reason
            this.callIds = callIds
            this.brokenOutputFor = brokenOutputFor
        }

        List<ToolResult> results() {
            callIds.collect { id ->
                new ToolResult.Output(new ProviderCallId(id), json(brokenOutputFor == id ? [wrong: 1] : [tag: 'blue']))
            }
        }
    }

    private final List<CloudResponsesHarness> harnesses = []

    def cleanup() {
        CloudResponsesHarness.closeAll(harnesses)
    }

    private static PeerReply completed(Delivery delivery, Map response) {
        ResponsesPeerReplies.completed(delivery, json(response) as JsonObject)
    }

    private static Map selection(Map named) {
        envelope(output: [functionCall(item: 'a' + named.firstId, id: named.firstId), message(named.text) + [id: 'message-' + named.firstId],
            functionCall(item: 'b' + named.secondId, id: named.secondId)], usage: USAGE)
    }

    private static Map functionCall(Map named) {
        [id: named.item, type: 'function_call', status: 'completed', name: 'lookup', call_id: named.id, arguments: CALL_ARGUMENTS]
    }

    private static List<Map> group(Map named) {
        [TURN_ITEM,
         functionCall(item: 'a' + named.firstId, id: named.firstId),
         message(named.text) + [id: 'message-' + named.firstId],
         functionCall(item: 'b' + named.secondId, id: named.secondId),
         [type: 'function_call_output', call_id: named.firstId, output: named.firstOutput],
         [type: 'function_call_output', call_id: named.secondId, output: named.secondOutput]]
    }

    private static void scriptReplies(CloudResponsesHarness harness, Defect defect) {
        switch (defect) {
            case Defect.UNFINISHED_PREVIEW -> harness.script.then(PeerReply.events(unfinishedStream()))
            case Defect.SWAPPED, Defect.MISSING, Defect.FOREIGN_CALL, Defect.WRONG_SCHEMA, Defect.OTHER_EXCHANGE ->
                harness.script.then(completed(Delivery.SINGLE, selection(text: 'Checking', firstId: 'first', secondId: 'second')))
        }
        switch (defect) {
            case Defect.OTHER_EXCHANGE -> harness.script.then(completed(Delivery.SINGLE, selection(text: 'Checking', firstId: 'first', secondId: 'second')))
            case Defect.SWAPPED, Defect.MISSING, Defect.FOREIGN_CALL, Defect.WRONG_SCHEMA, Defect.UNFINISHED_PREVIEW -> { }
        }
    }

    private static CallResult evidenceFor(CloudResponsesHarness harness, Defect defect, CallResult result) {
        switch (defect) {
            case Defect.OTHER_EXCHANGE -> harness.send(harness.prepare(offer: OFFER, turn: [ENTRY]))
            case Defect.SWAPPED, Defect.MISSING, Defect.FOREIGN_CALL, Defect.WRONG_SCHEMA, Defect.UNFINISHED_PREVIEW -> result
        }
    }

    private static List<ToolResult> outputs(ProviderCallId first, ProviderCallId second) {
        [new ToolResult.Output(first, json([tag: 'red'])), new ToolResult.Output(second, json([tag: 'blue']))]
    }

    private static HistoryCommitRequest commitRequest(CommittedHistory prior, Preparation prepared, CallResult result,
            List<ToolResult> results) {
        HistoryCommitRequest.builder().prior(prior).call(((Preparation.Prepared) prepared).call())
            .result(result).toolResults(results).build()
    }

    def 'counting a continuation sends the frozen committed calls and tool outputs without generating another reply'() {
        given:
        def harness = openIn(harnesses, delivery: Delivery.SINGLE)
        def committedGroup = [text: 'Checking', firstId: 'first', secondId: 'second',
            firstOutput: RED_OUTPUT, secondOutput: BLUE_OUTPUT]
        long counted = 123L
        def response = selection(committedGroup)
        def originalItems = ResponsesPeerReplies.text(json(response.output)).drop(1).dropRight(1)
        harness.script.then(completed(Delivery.SINGLE, response))
            .then(ResponsesPeerReplies.inputTokens(counted))
        def initial = harness.prepared(offer: OFFER, turn: [ENTRY])
        def selected = harness.send(initial)
        def commit = harness.client().commit(commitRequest(CommittedHistory.empty(), initial, selected, outputs(FIRST, SECOND)))
        assert commit instanceof HistoryCommit.Committed
        def continuation = harness.prepared(offer: OFFER, turn: [ENTRY], history: commit.history())
        def createBody = continuation.call().request().body()
        def countBody = harness.client().prepareInputTokenCount(continuation.call()).body()
        def expected = new groovy.json.JsonSlurper().parse(ResponsesData.expectedCountBody(createBody).toArray())

        when:
        def result = countOf(harness.client(), continuation.call())

        then:
        def requests = harness.peer.requests()
        verifyAll {
            result.outcome() == new InputTokenCountOutcome.Counted(new JsonNumber(counted.toString()))
            requests*.path() == [CREATE_PATH, COUNT_PATH]
            requests.last().body() == countBody
            new groovy.json.JsonSlurper().parse(countBody.toArray()) == expected
            new String(countBody.toArray(), 'UTF-8').contains(originalItems)
            new String(createBody.toArray(), 'UTF-8').contains(originalItems)
            body(continuation).input == [INSTRUCTION_ITEM] + group(committedGroup) + [TURN_ITEM]
        }
    }

    private static String unfinishedStream() {
        def position = [output_index: 0, item_id: 'item', content_index: 0]
        event(0, 'response.created', [response: envelope(status: 'in_progress', output: [])]) +
            event(1, 'response.output_item.added', [output_index: 0, item: [id: 'item', type: 'message', role: 'assistant']]) +
            event(2, 'response.content_part.added', position + [part: outputText('')]) +
            event(3, 'response.output_text.delta', position + [delta: 'Che'])
    }

    def 'the #delivery route freezes the committed group with the current input only after the whole group is committed'() {
        given:
        def harness = openIn(harnesses, delivery: delivery)
        harness.script.then(completed(delivery, selection(text: 'Checking', firstId: 'first', secondId: 'second')))

        when:
        def selected = harness.prepare(offer: OFFER, turn: [ENTRY])

        then:
        verifyAll {
            selected instanceof Preparation.Prepared
            body(selected).input == [INSTRUCTION_ITEM, TURN_ITEM]
        }

        when:
        def result = harness.send(selected)
        def beforeCommit = harness.prepare(offer: OFFER, turn: [ENTRY])

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.ToolCalls
            result.outcome().choices()*.call() == [FIRST, SECOND]
            body(beforeCommit).input == [INSTRUCTION_ITEM, TURN_ITEM]
        }

        when:
        def commit = harness.client().commit(commitRequest(CommittedHistory.empty(), selected, result, outputs(FIRST, SECOND)))

        then:
        commit instanceof HistoryCommit.Committed

        when:
        def next = harness.prepare(offer: OFFER, turn: [ENTRY], history: commit.history())

        then:
        verifyAll {
            next instanceof Preparation.Prepared
            body(next).input == [INSTRUCTION_ITEM] + group(text: 'Checking', firstId: 'first', secondId: 'second', firstOutput: RED_OUTPUT, secondOutput: BLUE_OUTPUT) + [TURN_ITEM]
        }

        where:
        delivery << [Delivery.SINGLE, Delivery.STREAM]
    }

    def 'each committed group follows its original binding and precedes the current input'() {
        given:
        def harness = openIn(harnesses)
        harness.script.then(completed(Delivery.SINGLE, selection(text: 'Checking', firstId: 'first', secondId: 'second')))
        harness.script.then(completed(Delivery.SINGLE, selection(text: 'Again', firstId: 'third', secondId: 'fourth')))
        def context = [offer: OFFER, shared: [COMMON], turn: [ENTRY]]

        when:
        def firstSelected = harness.prepare(context)

        then:
        firstSelected instanceof Preparation.Prepared

        when:
        def firstResult = harness.send(firstSelected)
        def firstCommit = harness.client().commit(commitRequest(CommittedHistory.empty(), firstSelected, firstResult, outputs(FIRST, SECOND)))

        then:
        firstCommit instanceof HistoryCommit.Committed

        when:
        def secondSelected = harness.prepare(context + [history: firstCommit.history()])

        then:
        secondSelected instanceof Preparation.Prepared

        when:
        def secondResult = harness.send(secondSelected)
        def secondCommit = harness.client().commit(commitRequest(firstCommit.history(), secondSelected, secondResult, outputs(THIRD, FOURTH)))

        then:
        secondCommit instanceof HistoryCommit.Committed

        when:
        def next = harness.prepare(context + [history: secondCommit.history()])

        then:
        verifyAll {
            next instanceof Preparation.Prepared
            body(next).input == [INSTRUCTION_ITEM, COMMON_ITEM] +
                group(text: 'Checking', firstId: 'first', secondId: 'second', firstOutput: RED_OUTPUT, secondOutput: BLUE_OUTPUT) +
                group(text: 'Again', firstId: 'third', secondId: 'fourth', firstOutput: RED_OUTPUT, secondOutput: BLUE_OUTPUT) + [TURN_ITEM]
        }
    }

    def 'a closed error from the producer is replayed as the producer error beside a normal output'() {
        given:
        def harness = openIn(harnesses)
        harness.script.then(completed(Delivery.SINGLE, selection(text: 'Checking', firstId: 'first', secondId: 'second')))

        when:
        def selected = harness.prepare(offer: OFFER, turn: [ENTRY])

        then:
        selected instanceof Preparation.Prepared

        when:
        def result = harness.send(selected)
        def commit = harness.client().commit(commitRequest(CommittedHistory.empty(), selected, result,
            [new ToolResult.Output(FIRST, json([tag: 'red'])), new ToolResult.ClosedError(SECOND, new ToolError('store closed'))]))

        then:
        commit instanceof HistoryCommit.Committed

        when:
        def next = harness.prepare(offer: OFFER, turn: [ENTRY], history: commit.history())

        then:
        verifyAll {
            next instanceof Preparation.Prepared
            body(next).input == [INSTRUCTION_ITEM] + group(text: 'Checking', firstId: 'first', secondId: 'second', firstOutput: RED_OUTPUT, secondOutput: CLOSED_ERROR_OUTPUT) + [TURN_ITEM]
        }
    }

    def 'a committed group that is #defect is refused and the next freeze holds no new turn'() {
        given:
        def harness = openIn(harnesses, delivery: defect.delivery)
        scriptReplies(harness, defect)

        when:
        def selected = harness.prepare(offer: OFFER, turn: [ENTRY])

        then:
        selected instanceof Preparation.Prepared

        when:
        def result = harness.send(selected)
        def evidence = evidenceFor(harness, defect, result)
        def commit = harness.client().commit(commitRequest(CommittedHistory.empty(), selected, evidence, defect.results()))
        def next = harness.prepare(offer: OFFER, turn: [ENTRY])

        then:
        verifyAll {
            commit == new HistoryCommit.Refused(defect.problem, defect.reason)
            body(next).input == [INSTRUCTION_ITEM, TURN_ITEM]
        }

        where:
        defect << Defect.values()
    }

    private enum RejectedGroup { UNKNOWN, MALFORMED, MIXED, REJECTED_FIRST }

    private static final String RAW_ARGUMENTS = ' { "tag" : "red" } '
    private static final String REPEATED_ARGUMENTS = '{"tag":"red","tag":"blue"}'
    private static final String PROVIDER_NAME = 'alpha_beta'
    private static final ToolOffer DOTTED_OFFER = new ToolOffer.Offered([tool(name: 'alpha.beta')], ToolSelectionMode.PARALLEL)

    private static ToolResult.ClosedError closed(ProviderCallId call) {
        new ToolResult.ClosedError(call, new ToolError('store closed'))
    }

    private static Map rejectedGroup(RejectedGroup scenario) {
        def accepted = providerCall('first', [name: PROVIDER_NAME, arguments: RAW_ARGUMENTS])
        def unknown = providerCall('second', [name: 'other'])
        def malformed = providerCall('second', [name: PROVIDER_NAME, arguments: '{"tag":'])
        def success = new ToolResult.Output(FIRST, json([tag: 'red']))
        def rejection = closed(SECOND)
        switch (scenario) {
            case RejectedGroup.UNKNOWN ->
                [parts: [unknown], calls: [unknown], results: [rejection], payloads: [CLOSED_ERROR_OUTPUT]]
            case RejectedGroup.MALFORMED ->
                [parts: [malformed], calls: [malformed], results: [rejection], payloads: [CLOSED_ERROR_OUTPUT]]
            case RejectedGroup.MIXED -> mixedGroup(accepted, success, rejection)
            case RejectedGroup.REJECTED_FIRST ->
                [parts: [unknown, accepted], calls: [unknown, accepted], results: [rejection, success],
                    payloads: [CLOSED_ERROR_OUTPUT, RED_OUTPUT]]
        }
    }

    private static Map mixedGroup(Map accepted, ToolResult.Output success, ToolResult.ClosedError rejection) {
        def repeated = providerCall('second', [name: PROVIDER_NAME, arguments: REPEATED_ARGUMENTS])
        def last = providerCall('third', [name: PROVIDER_NAME, arguments: CALL_ARGUMENTS])
        def reasoning = [id: 'analysis-item', type: 'reasoning', status: 'completed', summary: [], encrypted_content: 'protected']
        [parts: [accepted, message('Checking') + [phase: 'commentary'], repeated, reasoning, last], calls: [accepted, repeated, last],
         results: [success, rejection, new ToolResult.Output(THIRD, json([tag: 'blue']))],
         payloads: [RED_OUTPUT, CLOSED_ERROR_OUTPUT, BLUE_OUTPUT]]
    }

    private static List replayItems(Map selection) {
        def calls = selection.calls
        assert !calls.empty
        assert calls.size() == selection.payloads.size()
        def items = [TURN_ITEM] + selection.parts
        calls.eachWithIndex { call, index ->
            items.add([type: 'function_call_output', call_id: call.call_id, output: selection.payloads[index]])
        }
        items
    }

    def 'a verified #delivery #scenario group keeps its original reply and replays exact calls and results after commit and verified restore'() {
        given:
        def harness = openIn(harnesses, delivery: delivery)
        def recipient = openIn(harnesses, delivery: delivery)
        def selection = rejectedGroup(scenario)
        def response = envelope(output: selection.parts, usage: USAGE)
        harness.script.then(completed(delivery, response))
        def context = [offer: DOTTED_OFFER, turn: [ENTRY]]
        def initial = harness.prepared(context)
        assert body(initial).tools*.name == [PROVIDER_NAME]
        def result = harness.send(initial)
        def original = result.reply().orElseThrow()
        def parts = json(response.output).elements()
        assert !parts.empty
        assert original.parts().size() == parts.size()
        assert original.parts() == parts
        assert original.end() == End.TOOL_CALLS
        assert original.invocations().size() == selection.calls.size()
        assert original.invocations()*.call() == selection.results*.call()
        assert original.invocations().findAll { it instanceof Invocation.Rejected }*.call() == [SECOND]
        def accepted = original.invocations().findAll { it instanceof Invocation.Accepted }
        def outputs = selection.results.findAll { it instanceof ToolResult.Output }
        assert accepted.size() == outputs.size()
        assert accepted.collect { it.choice().tool() } == outputs.collect { tool(name: 'alpha.beta').reference() }
        assert result.outcome() instanceof CallOutcome.Answered
        assert result.outcome().answer() == new ExecutedAnswer.Invalid(OutputProblem.TOOL_SELECTION_INVALID)
        assert body(harness.prepared(context)).input == [INSTRUCTION_ITEM, TURN_ITEM]
        def expected = [INSTRUCTION_ITEM] + replayItems(selection) + [TURN_ITEM]

        when:
        def commit = harness.client().commit(commitRequest(CommittedHistory.empty(), initial, result, selection.results))

        then:
        commit instanceof HistoryCommit.Committed
        def next = harness.prepare(context + [history: commit.history()])
        next instanceof Preparation.Prepared
        def snapshot = harness.client().saveHistory(commit.history())
        def restored = recipient.client().restoreHistory(snapshot, { bytes -> bytes == snapshot })
        restored instanceof HistoryRestoration.Restored
        def replay = recipient.prepare(context + [history: restored.history()])
        replay instanceof Preparation.Prepared
        verifyAll {
            result.reply().orElseThrow() == original
            original.parts() == parts
            commit.history().turnCount() == 1
            restored.history().turnCount() == 1
            restored.history().turnDigest(0) == commit.history().turnDigest(0)
            body(next).input.size() == expected.size()
            body(next).input == expected
            body(replay).input == expected
            harness.peer.requests()*.path() == [CREATE_PATH]
            recipient.peer.requests().empty
        }

        where:
        [delivery, scenario] << [[Delivery.SINGLE, Delivery.STREAM], RejectedGroup.values()].combinations()
    }

    def 'a rejected group moves before the turn binding when a subsequent group is committed'() {
        given:
        def harness = openIn(harnesses)
        def earlier = rejectedGroup(RejectedGroup.REJECTED_FIRST)
        def latest = [text: 'Again', firstId: 'third', secondId: 'fourth', firstOutput: RED_OUTPUT, secondOutput: BLUE_OUTPUT]
        harness.script.then(completed(Delivery.SINGLE, envelope(output: earlier.parts, usage: USAGE)))
            .then(completed(Delivery.SINGLE, selection(latest)))
        def initial = harness.prepared(offer: DOTTED_OFFER, turn: [ENTRY])
        def first = harness.client().commit(commitRequest(CommittedHistory.empty(), initial, harness.send(initial), earlier.results))
        assert first instanceof HistoryCommit.Committed
        def current = harness.prepared(offer: OFFER, turn: [ENTRY], history: first.history())
        def selected = harness.send(current)
        def expected = [INSTRUCTION_ITEM] + replayItems(earlier) + group(latest) + [TURN_ITEM]

        when:
        def second = harness.client().commit(commitRequest(first.history(), current, selected, outputs(THIRD, FOURTH)))

        then:
        second instanceof HistoryCommit.Committed
        def next = harness.prepare(offer: OFFER, turn: [ENTRY], history: second.history())
        verifyAll {
            next instanceof Preparation.Prepared
            body(next).input.size() == expected.size()
            body(next).input == expected
            harness.peer.requests()*.path() == [CREATE_PATH, CREATE_PATH]
        }
    }

    private enum ResultFault { SUCCESS_FOR_REJECTION, SWAPPED, MISSING, DUPLICATE, FOREIGN, BAD_SCHEMA }

    private static List<ToolResult> invalidResults(ResultFault fault) {
        def accepted = new ToolResult.Output(FIRST, json([tag: 'red']))
        def rejected = closed(SECOND)
        switch (fault) {
            case ResultFault.SUCCESS_FOR_REJECTION -> [new ToolResult.Output(SECOND, json([tag: 'blue'])), accepted]
            case ResultFault.SWAPPED -> [accepted, rejected]
            case ResultFault.MISSING -> [rejected]
            case ResultFault.DUPLICATE -> [rejected, rejected]
            case ResultFault.FOREIGN -> [closed(THIRD), accepted]
            case ResultFault.BAD_SCHEMA -> [rejected, new ToolResult.Output(FIRST, json([wrong: 1]))]
        }
    }

    def 'a rejected group with #fault results cannot append any part of the turn or send again'() {
        given:
        def harness = openIn(harnesses)
        def selection = rejectedGroup(RejectedGroup.REJECTED_FIRST)
        harness.script.then(completed(Delivery.SINGLE, envelope(output: selection.parts, usage: USAGE)))
        def initial = harness.prepared(offer: DOTTED_OFFER, turn: [ENTRY])
        def result = harness.send(initial)
        assert result.reply().orElseThrow().invocations()*.call() == [SECOND, FIRST]
        def prior = CommittedHistory.empty()

        when:
        def commit = harness.client().commit(commitRequest(prior, initial, result, invalidResults(fault)))

        then:
        verifyAll {
            commit == new HistoryCommit.Refused(PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS)
            body(harness.prepared(offer: DOTTED_OFFER, turn: [ENTRY], history: prior)).input == [INSTRUCTION_ITEM, TURN_ITEM]
            harness.peer.requests()*.path() == [CREATE_PATH]
        }

        where:
        fault << ResultFault.values()
    }

    private enum EvidenceFault { OTHER_EXCHANGE, FOREIGN_CLIENT, INVALID_STRUCTURE, INCOMPLETE_STREAM, UNPROVEN, OVER_BUDGET }

    def 'a rejected group with #fault cannot supply history or cause another exchange at commit'() {
        given:
        def delivery = fault == EvidenceFault.INCOMPLETE_STREAM ? Delivery.STREAM : Delivery.SINGLE
        def harness = openIn(harnesses, delivery: delivery, frozenRequestBytes: BUDGET)
        def selection = rejectedGroup(RejectedGroup.UNKNOWN)
        def response = completed(delivery, envelope(output: selection.parts, usage: USAGE))
        def scripted = switch (fault) {
            case EvidenceFault.INVALID_STRUCTURE -> completed(delivery,
                envelope(output: selection.parts + [providerCall('second', [id: 'another-item'])], usage: USAGE))
            case EvidenceFault.INCOMPLETE_STREAM -> PeerReply.events(unfinishedStream())
            case EvidenceFault.UNPROVEN -> PeerReply.drop()
            case EvidenceFault.OTHER_EXCHANGE, EvidenceFault.FOREIGN_CLIENT, EvidenceFault.OVER_BUDGET -> response
        }
        harness.script.then(scripted)
        def context = [offer: DOTTED_OFFER, turn: [ENTRY]]
        def initial = harness.prepared(context)
        def result = harness.send(initial)
        if (fault == EvidenceFault.OVER_BUDGET) {
            assert result.reply().orElseThrow().invocations()*.call() == [SECOND]
        }
        if (fault == EvidenceFault.UNPROVEN) {
            assert result.handoff() instanceof HandoffEvidence.Unproven
        }
        if (fault == EvidenceFault.INVALID_STRUCTURE) {
            assert result.reply().orElseThrow().invocations().empty
        }
        if (fault == EvidenceFault.OTHER_EXCHANGE) {
            harness.script.then(response)
            def other = harness.send(harness.prepared(context))
            assert other.exchange() != result.exchange()
            result = other
        }
        def owner = fault == EvidenceFault.FOREIGN_CLIENT ? openIn(harnesses) : harness
        def results = fault == EvidenceFault.OVER_BUDGET ?
            [new ToolResult.ClosedError(SECOND, new ToolError('x' * BUDGET))] : selection.results
        def prior = CommittedHistory.empty()
        def requests = fault == EvidenceFault.OTHER_EXCHANGE ? [CREATE_PATH, CREATE_PATH] : [CREATE_PATH]

        when:
        def commit = owner.client().commit(commitRequest(prior, initial, result, results))

        then:
        verifyAll {
            commit == new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, fault == EvidenceFault.OVER_BUDGET ? HistoryRefusal.SEQUENCE : HistoryRefusal.REQUEST)
            body(owner.prepared(context + [history: prior])).input == [INSTRUCTION_ITEM, TURN_ITEM]
            harness.peer.requests()*.path() == requests
            owner.peer.requests().size() == (fault == EvidenceFault.FOREIGN_CLIENT ? 0 : requests.size())
        }

        where:
        fault << EvidenceFault.values()
    }

    def 'a matching client receives no history when authority rejects the rejected-group snapshot'() {
        given:
        def harness = openIn(harnesses)
        def recipient = openIn(harnesses)
        def selection = rejectedGroup(RejectedGroup.MALFORMED)
        harness.script.then(completed(Delivery.SINGLE, envelope(output: selection.parts, usage: USAGE)))
        def initial = harness.prepared(offer: DOTTED_OFFER, turn: [ENTRY])
        def commit = harness.client().commit(commitRequest(CommittedHistory.empty(), initial, harness.send(initial), selection.results))
        assert commit instanceof HistoryCommit.Committed
        def snapshot = harness.client().saveHistory(commit.history())
        def inspected = []

        when:
        def restored = recipient.client().restoreHistory(snapshot, { bytes ->
            inspected.add(bytes)
            false
        })

        then:
        verifyAll {
            inspected == [snapshot]
            restored == new HistoryRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE)
            harness.peer.requests()*.path() == [CREATE_PATH]
            recipient.peer.requests().empty
        }
    }
}
