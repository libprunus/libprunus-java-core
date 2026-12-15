package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.COUNT_PATH
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.CREATE_PATH
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.attemptOf
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.countOf
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.lateFirstWriteOf
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.DELIVERIES
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.chunks
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.cross
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.errorBody
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.jsonReply
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.textReply

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.libprunus.ai.client.SendOptions
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.PeerGate
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSource
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.outcome.InputTokenCountOutcome
import org.libprunus.ai.outcome.RefusalReason
import org.libprunus.ai.routing.FirstWriteFact
import org.libprunus.ai.routing.FirstWriteObservation
import org.libprunus.ai.routing.FirstWriteObserver
import org.libprunus.ai.routing.FirstWriteWatch
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonObject
import spock.lang.Specification

class InputTokenCountTransportIntegrationSpec extends Specification {
    private static final String REDIRECT_TARGET = 'https://redirected.example/v1/responses/input_tokens'
    private static final int RATE_LIMITED = 429
    private static final int GATED_CHUNK_BYTES = 64
    private static final Duration IN_FLIGHT_WINDOW = ClientWindow.WAIT.dividedBy(2)
    private enum Control { NO_ERROR_FIELDS, LEGACY_QUOTA_CODE_ONLY, LEGACY_RATE_CODE_ONLY, SLOW_DOWN_UNDER_OTHER_TYPE,
        SLOW_DOWN_AS_PLAIN_TEXT, BROKEN_ENVELOPE, PLAIN_TEXT_BUSY, QUOTA_TYPE_AND_CODE }

    private CloudResponsesHarness host
    private PeerGate gate

    def cleanup() {
        gate?.open()
        host?.close()
    }

    private static completion(Delivery delivery) {
        ResponsesPeerReplies.completed(delivery, ResponsesPeerReplies.envelope(ResponsesFixtures.json([:]) as JsonObject))
    }

    def 'a confirmed invalid-request refusal on #delivery is refused with its own exchange and handoff proof'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(jsonReply(400, errorBody(type: 'invalid_request_error', code: 'invalid_value')))
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() == new InputTokenCountOutcome.Refused(RefusalReason.INVALID_REQUEST)
            result.evidence().status() == Optional.of(400)
            result.path() == Optional.of(COUNT_PATH)
            result.handoff() instanceof HandoffEvidence.Proven
            result.handoff().exchange() == result.exchange()
            result.handoff().basis() == HandoffBasis.TRUSTED_RESPONSE
            host.peer.requests()*.path() == [COUNT_PATH]
        }

        where:
        delivery << DELIVERIES
    }

    def 'a refused count leaves the frozen call unclaimed and its body unchanged, so the call is still sent once'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(jsonReply(400, errorBody(type: 'invalid_request_error', code: 'invalid_value'))).then(completion(Delivery.SINGLE))
        def call = host.prepared().call()
        def frozenBody = call.request().body()

        when:
        def counted = countOf(host.client(), call)
        def sent = host.send(call)

        then:
        verifyAll {
            counted.outcome() instanceof InputTokenCountOutcome.Refused
            sent.outcome() instanceof CallOutcome.Answered
            call.request().body() == frozenBody
            host.peer.requests()*.path() == [COUNT_PATH, CREATE_PATH]
            host.peer.requests()*.body() == [ResponsesData.expectedCountBody(frozenBody), frozenBody]
        }
    }

    def 'a #code 429 on #delivery is uncertain with its status and provider code kept, never turned away or refused as a spend limit, and is not sent again'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(jsonReply(RATE_LIMITED, errorBody(type: type, code: code), fields))
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Uncertain
            !(result.outcome() instanceof InputTokenCountOutcome.TurnedAway)
            !(result.outcome() instanceof InputTokenCountOutcome.Refused)
            result.evidence().status() == Optional.of(RATE_LIMITED)
            result.evidence().providerCode() == Optional.of(code)
            result.handoff() instanceof HandoffEvidence.Proven
            result.handoff().basis() == HandoffBasis.TRUSTED_RESPONSE
            host.peer.requests()*.path() == [COUNT_PATH]
        }

        where:
        [delivery, type, code, fields] << cross(DELIVERIES, [
            ['rate_limit_error', 'slow_down', ['Retry-After': ['60']]],
            ['rate_limit_error', 'slow_down', [:]],
            ['insufficient_quota', 'insufficient_quota', [:]]])
    }

    def 'a #control rejection on #delivery is uncertain, neither turned away nor refused, and is not sent again'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(rejection(control))
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Uncertain
            !(result.outcome() instanceof InputTokenCountOutcome.TurnedAway)
            !(result.outcome() instanceof InputTokenCountOutcome.Refused)
            result.evidence().status() == Optional.of(RATE_LIMITED)
            host.peer.requests().size() == 1
        }

        where:
        [delivery, control] << [DELIVERIES, Control.values().toList()].combinations()
    }

    def 'a #status answer that proves no non-execution is uncertain with its status kept'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(reply)
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Uncertain
            result.evidence().status() == Optional.of(status)
            host.peer.requests().size() == 1
        }

        where:
        status | reply
        500    | jsonReply(500, errorBody(type: 'rate_limit_error', code: 'slow_down'), ['Retry-After': ['60']])
        502    | jsonReply(502, errorBody(type: 'server_error', code: 'bad_gateway'))
        503    | textReply(status: 503, mediaType: 'text/plain', body: 'unavailable')
        400    | textReply(status: 400, mediaType: 'text/plain', body: 'bad request')
        400    | jsonReply(400, '{"error":{"message":"Rejected"}}')
    }

    def 'a #status answer on #delivery is returned as the redirect it is and no second destination is contacted'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(PeerReply.sized(status, [Location: [REDIRECT_TARGET]], Bytes.copyOf(new byte[0])))
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Redirected
            result.outcome().response().status() == status
            result.outcome().response().exchange() == result.exchange()
            result.outcome().response().headers().find { it.name().equalsIgnoreCase('Location') }?.value() == REDIRECT_TARGET
            host.peer.requests()*.path() == [COUNT_PATH]
        }

        where:
        [delivery, status] << [DELIVERIES, [301, 302, 307, 308]].combinations()
    }

    def 'a dropped count is uncertain and later accepts a first-write observation for the same exchange and destination'() {
        given:
        def observation = Mock(FirstWriteObservation)
        def observer = new AtomicReference<FirstWriteObserver>()
        def watch = Stub(FirstWriteWatch)
        host = new CloudResponsesHarness(firstWriteObservation: observation)
        host.script.then(PeerReply.drop())
        def call = host.prepared().call()
        def exchange = new ExchangeId('dropped-count')
        def attempt = attemptOf(exchange, SendOptions.Start.ALLOW, new AtomicInteger())

        when:
        def result = countOf(host.client(), call, [attempt: attempt])
        def pendingBeforeObservation = !result.lateFirstWrite().toCompletableFuture().isDone()
        observer.get().written(new FirstWriteFact(exchange, call.description().destination(), CloudResponsesHarness.ATTEMPT_CLOCK.instant()))
        def late = lateFirstWriteOf(result)

        then:
        1 * observation.watchFirstWrite(exchange, _) >> { ExchangeId watched, FirstWriteObserver attached ->
            observer.set(attached)
            Optional.of(watch)
        }
        0 * observation._
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Uncertain
            result.handoff() instanceof HandoffEvidence.Unproven
            result.exchange() == exchange
            host.peer.requests()*.method() == ['POST']
            host.peer.requests()*.path() == [COUNT_PATH]
            host.peer.requests()*.body() == [ResponsesData.expectedCountBody(call.request().body())]
            pendingBeforeObservation
            late.present
            late.map { it.exchange() } == Optional.of(result.exchange())
            late.map { it.destination() } == Optional.of(result.destination())
        }
    }

    def 'an attempt that allows the start is consumed once and names the count exchange'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(ResponsesPeerReplies.inputTokens(5))
        def call = host.prepared().call()
        def exchange = new ExchangeId('count-exchange')
        def consumed = new AtomicInteger()

        when:
        def result = countOf(host.client(), call, [attempt: attemptOf(exchange, SendOptions.Start.ALLOW, consumed)])

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Counted
            result.exchange() == exchange
            result.handoff().exchange() == exchange
            consumed.get() == 1
            host.peer.requests()*.path() == [COUNT_PATH]
        }
    }

    def 'an attempt decision #decision stops before handoff at the authority with the attempt exchange and no request'() {
        given:
        host = new CloudResponsesHarness()
        def call = host.prepared().call()
        def exchange = new ExchangeId('authority-stop')
        def consumed = new AtomicInteger()

        when:
        def result = countOf(host.client(), call, [attempt: attemptOf(exchange, decision, consumed)])

        then:
        verifyAll {
            result.outcome() == new InputTokenCountOutcome.StoppedBeforeHandoff(HandoffStopReason.AUTHORITY)
            result.exchange() == exchange
            result.handoff() instanceof HandoffEvidence.Unproven
            consumed.get() == 1
            host.peer.requests().empty
        }

        where:
        decision << [SendOptions.Start.CLOSED, SendOptions.Start.UNAVAILABLE]
    }

    def 'an expired window returns not started without consuming the attempt or sending a request'() {
        given:
        host = new CloudResponsesHarness()
        def call = host.prepared().call()
        def window = new ClientWindow()
        def consumed = new AtomicInteger()
        window.expire()

        when:
        def result = countOf(host.client(), call,
            [window: window.original(), attempt: attemptOf(new ExchangeId('expired'), SendOptions.Start.ALLOW, consumed)])

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.NotStarted
            result.handoff() instanceof HandoffEvidence.Unproven
            consumed.get() == 0
            host.peer.requests().empty
        }
    }

    def 'a cancelled count stops before handoff as cancelled and sends no request'() {
        given:
        host = new CloudResponsesHarness()
        def call = host.prepared().call()
        def cancellation = CancellationSource.create()
        cancellation.cancel()

        when:
        def result = countOf(host.client(), call, [cancellation: cancellation.signal()])

        then:
        verifyAll {
            result.outcome() == new InputTokenCountOutcome.StoppedBeforeHandoff(HandoffStopReason.CANCELLED)
            result.handoff() instanceof HandoffEvidence.Unproven
            host.peer.requests().empty
        }
    }

    def 'a count on a closed client stops before handoff as client closed and sends no request'() {
        given:
        host = new CloudResponsesHarness()
        def call = host.prepared().call()
        host.client().shutdown()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() == new InputTokenCountOutcome.StoppedBeforeHandoff(HandoffStopReason.CLIENT_CLOSED)
            result.handoff() instanceof HandoffEvidence.Unproven
            host.peer.requests().empty
        }
    }

    def 'a count refused for capacity while another exchange is in flight is stopped at admission and sends no count request'() {
        given:
        host = new CloudResponsesHarness()
        gate = new PeerGate()
        host.script.then(PeerReply.gated(gate).mediaType('application/json')
            .after(chunks(ResponsesPeerReplies.text(ResponsesPeerReplies.envelope(ResponsesFixtures.json([:]) as JsonObject)), GATED_CHUNK_BYTES))
            .build())
        def inFlight = CompletableFuture.supplyAsync { host.prepareAndSend() }
        gate.awaitReached()
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() == new InputTokenCountOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
            result.handoff() instanceof HandoffEvidence.Unproven
            host.peer.requests()*.path() == [CREATE_PATH]
        }

        cleanup:
        gate.open()
        inFlight.get(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS)
    }

    def 'a count cancelled after the request was handed off is uncertain and is not sent again'() {
        given:
        host = new CloudResponsesHarness()
        gate = new PeerGate()
        host.script.then(PeerReply.gated(gate).mediaType('application/json')
            .after(chunks('{"object":"response.input_tokens","input_tokens":5}', GATED_CHUNK_BYTES)).build())
        def call = host.prepared().call()
        def cancellation = CancellationSource.create()
        def pending = CompletableFuture.supplyAsync { countOf(host.client(), call, [cancellation: cancellation.signal()]) }
        gate.awaitReached()

        when:
        cancellation.cancel()
        def result = pending.get(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Uncertain
            !(result.outcome() instanceof InputTokenCountOutcome.Counted)
            host.peer.requests()*.path() == [COUNT_PATH]
        }
    }

    def 'a count whose total window expires with the reply held stays uncertain and is not sent again'() {
        given:
        host = new CloudResponsesHarness()
        gate = new PeerGate()
        host.script.then(PeerReply.gated(gate).mediaType('application/json')
            .after(chunks('{"object":"response.input_tokens","input_tokens":5}', GATED_CHUNK_BYTES)).build())
        def call = host.prepared().call()
        def pending = CompletableFuture.supplyAsync {
            countOf(host.client(), call, [window: CallWindow.starting(IN_FLIGHT_WINDOW)])
        }

        when:
        gate.awaitReached()
        def result = pending.get(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Uncertain
            !(result.outcome() instanceof InputTokenCountOutcome.Counted)
            host.peer.requests()*.path() == [COUNT_PATH]
        }

        cleanup:
        gate?.open()
        pending?.cancel(false)
    }

    private static PeerReply rejection(Control control) {
        def slowDown = errorBody(type: 'rate_limit_error', code: 'slow_down')
        def delay = ['Retry-After': ['60']]
        switch (control) {
            case Control.NO_ERROR_FIELDS -> jsonReply(RATE_LIMITED, '{"error":{"message":"Rejected"}}', delay)
            case Control.LEGACY_QUOTA_CODE_ONLY -> jsonReply(RATE_LIMITED, errorBody(code: 'insufficient_quota'))
            case Control.LEGACY_RATE_CODE_ONLY -> jsonReply(RATE_LIMITED, errorBody(code: 'rate_limit_exceeded'), delay)
            case Control.SLOW_DOWN_UNDER_OTHER_TYPE -> jsonReply(RATE_LIMITED, errorBody(type: 'invalid_request_error', code: 'slow_down'), delay)
            case Control.SLOW_DOWN_AS_PLAIN_TEXT -> textReply(status: RATE_LIMITED, mediaType: 'text/plain', body: slowDown, headers: delay)
            case Control.BROKEN_ENVELOPE -> jsonReply(RATE_LIMITED, slowDown.dropRight(1), delay)
            case Control.PLAIN_TEXT_BUSY -> textReply(status: RATE_LIMITED, mediaType: 'text/plain', body: 'busy')
            case Control.QUOTA_TYPE_AND_CODE -> jsonReply(RATE_LIMITED, errorBody(type: 'insufficient_quota', code: 'insufficient_quota'))
        }
    }

}
