package org.libprunus.ai.client

import static org.libprunus.ai.client.fixture.ClientWindow.WAIT
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.outcome.InputTokenCountOutcome
import org.libprunus.ai.protocol.InputTokenCounting
import org.libprunus.ai.protocol.ProtocolDecoderFactory
import org.libprunus.ai.protocol.ProtocolPlan
import org.libprunus.ai.protocol.ProtocolTransport
import org.libprunus.ai.protocol.SingleCallProjection
import org.libprunus.ai.protocol.TransportSubmission
import org.libprunus.ai.wire.FrozenRequest
import spock.lang.AutoCleanup
import spock.lang.Specification

class CallSenderInputTokenCountSpec extends Specification {
    private static final String COUNT_PATH = '/count'

    interface CountingProjection extends SingleCallProjection, InputTokenCounting {}

    private final workers = Executors.newSingleThreadExecutor()
    private final observers = new ObservationDelivery(workers, 1)
    private final clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def cleanup() {
        workers.shutdownNow()
        assert workers.awaitTermination(WAIT.toNanos(), TimeUnit.NANOSECONDS): 'Stopping call observation worker'
    }

    private FrozenCall countingCall() {
        def call = host.client().prepare(host.request()).call()
        def route = call.decoding().route()
        def original = call.input.plan()
        def projection = Stub(CountingProjection) {
            projectCount(_) >> { SingleCallProjection.Encoding.Encoded generation ->
                def create = generation.request()
                def count = new FrozenRequest(create.method(), COUNT_PATH, create.headers(), create.body())
                return { -> count } as SingleCallProjection.Encoding.Encoded
            }
        }
        def plan = ProtocolPlan.builder(original.registration(), original.adapter())
            .batchOperations(original.batchOperations()).toolNameLimit(original.toolNameLimit())
            .routeSupport(route, original.routeSupport(route)).projection(route, projection)
            .decoder(route, { exchange -> original.openDecoder(exchange.exchange(), exchange.route()) } as ProtocolDecoderFactory).build()
        def input = new SingleCallProjection.Input(plan, call.input.request(), call.input.generation(), call.input.tools(), call.input.history())
        def binding = new FrozenCall.Binding(call.description(), input, call.decoding())
        new FrozenCall(binding, call.request(), call.encoding, call.maximumBytes)
    }

    private static boolean claimed(FrozenCall call) {
        call.claimed.get()
    }

    def 'a send is admitted as a SINGLE attempt over the frozen request and claims the call'() {
        given:
        def transport = Mock(ProtocolTransport)
        def sender = new CallSender(transport, clock, PROFILE, observers)
        def call = host.client().prepare(host.request()).call()
        def reservations = []

        when:
        def result = sender.send(call, SendOptions.builder().window(host.time.original()).build())

        then:
        1 * transport.tryReserve(_) >> { TransportSubmission.OriginalAttempt proposed ->
            reservations.add(proposed)
            Optional.empty()
        }
        0 * transport._
        verifyAll {
            reservations.size() == 1
            reservations.first().operation() == AdmissionOperation.SINGLE
            reservations.first().request() == call.request()
            reservations.first().exchange() == result.exchange()
            result.outcome() == new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
            claimed(call)
            host.peer.requests().empty
        }
    }

    def 'a count using #capacity requests capacity as INPUT_TOKEN_COUNT without consuming the attempt or claiming the call'() {
        given:
        def transport = Mock(ProtocolTransport.Waiting)
        def sender = new CallSender(transport, clock, PROFILE, observers)
        def call = countingCall()
        def reservations = []
        def exchange = new ExchangeId('count-attempt')
        def attempt = Mock(SendOptions.Attempt)
        def options = SendOptions.builder().window(host.time.original()).capacity(capacity).attempt(attempt).build()

        when:
        def result = sender.count(call, options)

        then:
        1 * attempt.exchange() >> exchange
        1 * transport."$reservationMethod"(_) >> { TransportSubmission.OriginalAttempt proposed ->
            reservations.add(proposed)
            Optional.empty()
        }
        0 * attempt.consume()
        0 * transport._
        verifyAll {
            reservations.size() == 1
            reservations.first().operation() == AdmissionOperation.INPUT_TOKEN_COUNT
            reservations.first().route() == call.decoding().route()
            reservations.first().destination() == call.description().destination()
            reservations.first().request().path() == COUNT_PATH
            reservations.first().request().body() == call.request().body()
            reservations.first().exchange() == exchange
            result.exchange() == exchange
            result.path() == Optional.of(COUNT_PATH)
            result.outcome() == new InputTokenCountOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
            result.handoff() instanceof HandoffEvidence.Unproven
            !claimed(call)
            host.peer.requests().empty
        }

        where:
        capacity                       || reservationMethod
        SendOptions.Capacity.IMMEDIATE || 'tryReserve'
        SendOptions.Capacity.WAIT      || 'awaitReservation'
    }

    def 'a count followed by a send on the same call is admitted first as a count and then as a single attempt with distinct exchanges'() {
        given:
        def transport = Mock(ProtocolTransport)
        def sender = new CallSender(transport, clock, PROFILE, observers)
        def call = countingCall()
        def reservations = []

        when:
        def counted = sender.count(call, SendOptions.builder().window(host.time.original()).build())
        def sent = sender.send(call, SendOptions.builder().window(host.time.original()).build())

        then:
        2 * transport.tryReserve(_) >> { TransportSubmission.OriginalAttempt proposed ->
            reservations.add(proposed)
            Optional.empty()
        }
        0 * transport._
        verifyAll {
            reservations*.operation() == [AdmissionOperation.INPUT_TOKEN_COUNT, AdmissionOperation.SINGLE]
            reservations*.request()*.path() == [COUNT_PATH, call.request().path()]
            counted.exchange() != sent.exchange()
            claimed(call)
        }
    }
}
