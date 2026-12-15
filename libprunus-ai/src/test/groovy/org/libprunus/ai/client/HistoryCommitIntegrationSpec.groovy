package org.libprunus.ai.client

import static org.libprunus.ai.request.fixture.RequestTestData.offeredTools
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.ProviderCallId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ToolChoice
import org.libprunus.ai.protocol.SingleCallDecoder
import org.libprunus.ai.request.CommittedHistory
import org.libprunus.ai.request.ToolError
import org.libprunus.ai.request.ToolReference
import org.libprunus.ai.request.ToolResult
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import spock.lang.AutoCleanup
import spock.lang.Specification

class HistoryCommitIntegrationSpec extends Specification {
    private static final ProviderCallId FIRST = new ProviderCallId('first')
    private static final ProviderCallId SECOND = new ProviderCallId('second')
    private static final JsonObject NO_ARGUMENTS = new JsonObject([])
    private static final ToolResult FIRST_RESULT = new ToolResult.Output(FIRST, new JsonString('found'))
    private static final ToolResult SECOND_RESULT = new ToolResult.Output(SECOND, new JsonString('accepted'))
    private enum Group { ORIGINAL, SHORT, REORDERED, REPEATED, UNREGISTERED }
    private enum Continuation { ABSENT, REFUSED, EMPTY, TOO_LARGE }

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'prepared decoding retains ordered typed history references independently of its source list'() {
        given:
        def first = new HistoryReference(org.libprunus.core.bytes.Bytes.copyOf(new byte[32]))
        def next = new byte[32]
        next[0] = 1
        def second = new HistoryReference(org.libprunus.core.bytes.Bytes.copyOf(next))
        def history = [second, first, second]
        def frozen = host.client().prepare(host.request()).call().decoding()

        when:
        def decoding = new PreparedDecoding(frozen.route(), frozen.shape(), frozen.tools(), history)
        history.clear()

        then:
        decoding.history() == [second, first, second]
        host.peer.requests().empty
    }

    def 'only the original client can prepare with the verified turn issued by commit'() {
        given:
        def client = host.client(continuations: true)
        def frozen = client.prepare(host.request()).call()
        def result = client.send(frozen, SendOptions.builder().window(host.time.original()).build())
        def commit = HistoryCommitRequest.builder().prior(CommittedHistory.empty()).call(frozen).result(result).build()

        when:
        def history = client.commit(commit).history()

        then:
        history.model().orElseThrow() == host.identity
        history.turnCount() == 1
        client.prepare(host.request(history: history)).call().decoding().history()*.digest() == [history.turnDigest(0)]
        host.client().prepare(host.request(history: history)).problem() == PreparationProblem.HISTORY_UNAVAILABLE
        host.peer.requests().size() == 1
    }

    def 'a later send replays the exact accepted sequence'() {
        given:
        def client = host.client(continuations: true)
        def first = client.prepare(host.request()).call()
        def result = client.send(first, SendOptions.builder().window(host.time.original()).build())
        def commit = HistoryCommitRequest.builder().prior(CommittedHistory.empty()).call(first).result(result).build()
        def history = client.commit(commit).history()
        def next = host.request(history: history)

        when:
        def second = client.send(client.prepare(next).call(), SendOptions.builder().window(host.time.original()).build())

        then:
        second.outcome() instanceof CallOutcome.Answered
        host.peer.requests().size() == 2
        host.peer.requests().last().body() == org.libprunus.ai.request.fixture.RequestTestData.utf8(
            '{"prompt":"Écrire «a».","history":[' + StandaloneCalls.ANSWER + ']}')
    }

    def 'a failing original turn verifier yields no committed history'() {
        given:
        def client = host.client(continuations: true)
        def call = client.prepare(host.request()).call()
        def sent = client.send(call, SendOptions.builder().window(host.time.original()).build())
        def failure = { results -> throw new IllegalStateException() } as org.libprunus.ai.protocol.SingleCallDecoder.VerifiedTurn
        def result = new CallResult(call, sent.exchange(), sent.outcome(), sent.handoff(), Optional.of(failure), sent.reply(), sent.receivedBytes(), sent.capture(), sent.lateFirstWrite(), sent.exchangeTrace())
        def commit = HistoryCommitRequest.builder().prior(CommittedHistory.empty()).call(call).result(result).build()
        def log = new RefusalLogCapture()

        when:
        def outcome = client.commit(commit)

        then:
        outcome == new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.SEQUENCE)
        host.peer.requests().size() == 1
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), PreparationProblem.HISTORY_UNAVAILABLE.name())

        cleanup:
        log?.close()
    }

    def 'a trusted answer without verified continuation material cannot add a turn or trigger another send'() {
        given:
        def client = host.client()
        def frozen = client.prepare(host.request()).call()
        def prior = CommittedHistory.empty()
        def result = client.send(frozen, SendOptions.builder().window(host.time.original()).build())
        assert result.outcome() instanceof CallOutcome.Answered
        def input = HistoryCommitRequest.builder().call(frozen).result(result).prior(prior).toolResults([]).build()
        def log = new RefusalLogCapture()

        when:
        def committed = client.commit(input)

        then:
        verifyAll {
            committed == new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.REQUEST)
            prior.turns().empty
            host.peer.requests()*.body() == [frozen.request().body()]
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), PreparationProblem.HISTORY_UNAVAILABLE.name())

        cleanup:
        log?.close()
    }

    def 'committing an original tool history with the complete ordered group of registered calls commits it'() {
        when:
        def outcome = committing(Group.ORIGINAL)
        def committed = outcome.committed

        then:
        verifyAll {
            committed instanceof HistoryCommit.Committed
            committed.history().model() == Optional.of(host.identity)
            committed.history().turnCount() == 1
            committed.history().turns().first().results == 2
            outcome.verifications == [[FIRST_RESULT, SECOND_RESULT]]
            outcome.prior.turns().isEmpty()
            host.peer.requests()*.body() == [outcome.call.request().body()]
            outcome.log.events.isEmpty()
        }

        cleanup:
        outcome?.log?.close()
    }

    def 'committing a tool history that is not the complete ordered group of registered calls (#group) is refused'() {
        when:
        def outcome = committing(group)

        then:
        verifyAll {
            outcome.committed == new HistoryCommit.Refused(PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS)
            outcome.verifications.isEmpty()
            outcome.prior.turns().isEmpty()
            host.peer.requests()*.body() == [outcome.call.request().body()]
        }
        outcome.log.assertRefusal(RefusalRule.CONSTRAINT.label(), PreparationProblem.CALL_INVALID.name())

        cleanup:
        outcome?.log?.close()

        where:
        group << [Group.SHORT, Group.REORDERED, Group.REPEATED, Group.UNREGISTERED]
    }

    def 'a closed error reaches the turn verifier as the producer reported it beside a normal output'() {
        given:
        def offer = offeredTools()
        def client = host.client()
        def call = client.prepare(host.request(tools: offer)).call()
        def sent = client.send(call, SendOptions.builder().window(host.time.original()).build())
        def registered = offer.tools().first().reference()
        def choices = [new ToolChoice(registered, FIRST, NO_ARGUMENTS), new ToolChoice(registered, SECOND, NO_ARGUMENTS)]
        def failed = new ToolResult.ClosedError(SECOND, new ToolError('store closed'))
        def verifications = []
        def continuation = { ordered ->
            verifications.add(ordered)
            Optional.of(utf8('{"state":"accepted"}'))
        } as SingleCallDecoder.VerifiedTurn
        def result = new CallResult(call, sent.exchange(), new CallOutcome.ToolCalls(choices, sent.outcome().evidence()),
            sent.handoff(), Optional.of(continuation), sent.reply(), sent.receivedBytes(), sent.capture(), sent.lateFirstWrite(), sent.exchangeTrace())
        def input = HistoryCommitRequest.builder().call(call).result(result).prior(CommittedHistory.empty())
            .toolResults([FIRST_RESULT, failed]).build()

        when:
        def committed = client.commit(input)

        then:
        verifyAll {
            committed instanceof HistoryCommit.Committed
            committed.history().turns().first().results == 2
            verifications == [[FIRST_RESULT, failed]]
            verifications.first()[0] instanceof ToolResult.Output
            verifications.first()[1] instanceof ToolResult.ClosedError
            host.peer.requests()*.body() == [call.request().body()]
        }
    }

    def 'a #state verified sequence never becomes a committed turn'() {
        given:
        int maximum = StandaloneCalls.MAXIMUM
        def client = host.client(frozenRequestBytes: maximum)
        def call = client.prepare(host.request()).call()
        def sent = client.send(call, SendOptions.builder().window(host.time.original()).build())
        def calls = []
        def continuation = { ordered ->
            calls.add(ordered)
            switch (state) {
                case Continuation.ABSENT -> null
                case Continuation.REFUSED -> Optional.empty()
                case Continuation.EMPTY -> Optional.of(utf8(''))
                case Continuation.TOO_LARGE -> Optional.of(utf8('x' * (maximum + 1)))
            }
        } as SingleCallDecoder.VerifiedTurn
        def result = new CallResult(call, sent.exchange(), sent.outcome(), sent.handoff(), Optional.of(continuation), sent.reply(), sent.receivedBytes(), sent.capture(), sent.lateFirstWrite(), sent.exchangeTrace())
        def prior = CommittedHistory.empty()
        def input = HistoryCommitRequest.builder().call(call).result(result).prior(prior).build()
        def log = new RefusalLogCapture()

        when:
        def committed = client.commit(input)

        then:
        verifyAll {
            committed == new HistoryCommit.Refused(problem, reason)
            calls == [[]]
            prior.turns().isEmpty()
            host.peer.requests()*.body() == [call.request().body()]
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), problem.name())

        cleanup:
        log?.close()

        where:
        state                  || problem                                 | reason
        Continuation.ABSENT    || PreparationProblem.HISTORY_UNAVAILABLE | HistoryRefusal.SEQUENCE
        Continuation.REFUSED   || PreparationProblem.CALL_INVALID         | HistoryRefusal.RESULTS
        Continuation.EMPTY     || PreparationProblem.HISTORY_UNAVAILABLE | HistoryRefusal.SEQUENCE
        Continuation.TOO_LARGE || PreparationProblem.HISTORY_UNAVAILABLE | HistoryRefusal.SEQUENCE
    }

    private Map committing(Group group) {
        def offer = offeredTools()
        def request = host.request(tools: offer)
        def client = host.client()
        def call = client.prepare(request).call()
        def sent = client.send(call, SendOptions.builder().window(host.time.original()).build())
        def registered = offer.tools().first().reference()
        def other = new ToolReference('unregistered', registered.contentHash())
        def secondChoice = group == Group.REPEATED ? FIRST : SECOND
        def choices = [new ToolChoice(registered, FIRST, NO_ARGUMENTS),
            new ToolChoice(group == Group.UNREGISTERED ? other : registered, secondChoice, NO_ARGUMENTS)]
        def toolResults = switch (group) {
            case Group.ORIGINAL, Group.UNREGISTERED -> [FIRST_RESULT, SECOND_RESULT]
            case Group.SHORT -> [FIRST_RESULT]
            case Group.REORDERED -> [SECOND_RESULT, FIRST_RESULT]
            case Group.REPEATED -> [FIRST_RESULT, FIRST_RESULT]
        }
        def verifications = []
        def continuation = { ordered ->
            verifications.add(ordered)
            Optional.of(utf8('{"state":"accepted"}'))
        } as SingleCallDecoder.VerifiedTurn
        def result = new CallResult(call, sent.exchange(), new CallOutcome.ToolCalls(choices, sent.outcome().evidence()),
            sent.handoff(), Optional.of(continuation), sent.reply(), sent.receivedBytes(), sent.capture(), sent.lateFirstWrite(), sent.exchangeTrace())
        def prior = CommittedHistory.empty()
        def input = HistoryCommitRequest.builder().call(call).result(result).prior(prior).toolResults(toolResults).build()

        def log = new RefusalLogCapture()
        [call: call, prior: prior, verifications: verifications, log: log, committed: client.commit(input)]
    }
}
