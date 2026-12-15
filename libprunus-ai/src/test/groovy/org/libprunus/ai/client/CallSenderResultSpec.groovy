package org.libprunus.ai.client

import static org.libprunus.ai.client.fixture.ClientWindow.WAIT
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.ai.outcome.*
import org.libprunus.ai.outcome.fixture.OutcomeFacts
import org.libprunus.ai.protocol.ProtocolDecoderFactory
import org.libprunus.ai.protocol.ProtocolPlan
import org.libprunus.ai.protocol.ProtocolTransport
import org.libprunus.ai.protocol.SingleCallDecoder
import org.libprunus.ai.protocol.SingleCallProjection
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.protocol.TransportSubmission
import org.libprunus.ai.routing.FirstWriteFact
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import org.libprunus.ai.wire.ReceiveBoundary
import spock.lang.AutoCleanup
import spock.lang.Specification

class CallSenderResultSpec extends Specification {
    private static final ExchangeId ORIGINAL = new ExchangeId('original')
    private static final ExchangeId NEIGHBOR = new ExchangeId('neighbor')
    private static final TransportEvidence EVIDENCE = TransportEvidence.builder().status(200).build()
    private static final ReceptionLimits RECEPTION = ReceptionLimits.builder().build()
    private static final HandoffEvidence.Proven PROOF = new HandoffEvidence.Proven(ORIGINAL, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH)

    private enum Evidence { ORIGINAL, NO_EXECUTE, NO_PROOF, NO_EOF, FOREIGN_ATTEMPT, FOREIGN_PROOF }
    private enum DecoderOutput { ORIGINAL, FOREIGN_EXCHANGE, FOREIGN_OBSERVATION, FAILED }
    private enum FirstWrite { MATCHING, FOREIGN_EXCHANGE, FOREIGN_RECEIVER }
    private enum Redirect { ORIGINAL, NEIGHBOR }

    private final workers = Executors.newSingleThreadExecutor()
    private final observers = new ObservationDelivery(workers, 1)
    private final clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
    private TransportSubmission.OriginalAttempt reservedAttempt
    private TransportExchange.Result transportResult

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def cleanup() {
        workers.shutdownNow()
        assert workers.awaitTermination(WAIT.toNanos(), TimeUnit.NANOSECONDS): 'Stopping call observation worker'
    }

    def 'the sender releases an answer only after an original, proved and fully received response'() {
        given:
        def decoder = Mock(SingleCallDecoder)
        def frozen = frozenWithDecoder(decoder)
        def processing = new ObservedProcessing.Verified(frozen.decoding().route().processing(), ProcessingEvidenceBasis.TRUSTED_RESPONSE)
        def answer = new ExecutedAnswer.Candidate(new Answer.Text('entry'))
        def expectedCalls = proof == Evidence.ORIGINAL ? 1 : 0

        when:
        def result = send(frozen) { original ->
            receipt(proof == Evidence.FOREIGN_ATTEMPT ? copyAttempt(original) : original, proof)
        }

        then:
        expectedCalls * decoder.finish({
            it.original().is(reservedAttempt)
            it.received().is(transportResult)
            it.encoding() == frozen.encoding
        }) >> { SingleCallDecoder.FinishInput input ->
            new SingleCallDecoder.Decoded(ORIGINAL,
                input.observations().answered(ORIGINAL, answer, processing, OutcomeFacts.usage()), Optional.empty())
        }
        0 * decoder._
        verifyAll {
            result.exchange() == ORIGINAL
            result.continuation.isEmpty()
            if (proof == Evidence.ORIGINAL) {
                assert result.outcome().answer() == answer
                assert result.handoff() == PROOF
            } else {
                assert result.outcome() instanceof CallOutcome.Uncertain
                assert result.outcome().evidence().usage().quantity(Dimension.TOTAL_INPUT) instanceof Quantity.Unreported
            }
            host.peer.requests().isEmpty()
        }

        where:
        proof << Evidence.values()
    }

    def 'a #output decoder completion cannot release a foreign answer or a continuation'() {
        given:
        def decoder = Mock(SingleCallDecoder)
        def frozen = frozenWithDecoder(decoder)
        def processing = new ObservedProcessing.Verified(frozen.decoding().route().processing(), ProcessingEvidenceBasis.TRUSTED_RESPONSE)
        def answer = new ExecutedAnswer.Candidate(new Answer.Text('entry'))
        def continuation = { ignored -> Optional.of(utf8('entry')) } as SingleCallDecoder.VerifiedTurn

        when:
        def result = send(frozen) { original -> receipt(original, Evidence.ORIGINAL) }

        then:
        1 * decoder.finish({
            it.original().is(reservedAttempt)
            it.received().is(transportResult)
            it.encoding() == frozen.encoding
        }) >> { SingleCallDecoder.FinishInput input ->
            switch (output) {
                case DecoderOutput.ORIGINAL -> new SingleCallDecoder.Decoded(ORIGINAL,
                    input.observations().answered(ORIGINAL, answer, processing, OutcomeFacts.usage()), Optional.of(continuation))
                case DecoderOutput.FOREIGN_EXCHANGE -> new SingleCallDecoder.Decoded(NEIGHBOR,
                    input.observations().answered(ORIGINAL, answer, processing, OutcomeFacts.usage()), Optional.of(continuation))
                case DecoderOutput.FOREIGN_OBSERVATION -> new SingleCallDecoder.Decoded(ORIGINAL,
                    new CallOutcome.Answered(answer, OutcomeFacts.observation(EVIDENCE)), Optional.of(continuation))
                case DecoderOutput.FAILED -> throw new IllegalArgumentException('Invalid terminal response')
            }
        }
        0 * decoder._
        verifyAll {
            result.exchange() == ORIGINAL
            result.handoff() == PROOF
            if (output == DecoderOutput.ORIGINAL) {
                assert result.outcome().answer() == answer
                assert result.continuation == Optional.of(continuation)
            } else {
                assert result.outcome() instanceof CallOutcome.Uncertain
                assert result.continuation.isEmpty()
            }
            result.outcome().evidence().transport() == EVIDENCE
            host.peer.requests().isEmpty()
        }

        where:
        output << DecoderOutput.values()
    }

    def 'an uncertain original releases late first-write evidence only for its own exchange and receiver'() {
        given:
        def decoder = Mock(SingleCallDecoder)
        def frozen = frozenWithDecoder(decoder)
        def destination = frozen.description().destination()
        def different = new DestinationBinding(destination.endpoint(), new ReceiverId('neighbor'), destination.account())
        def witnessed = new FirstWriteFact(binding == FirstWrite.FOREIGN_EXCHANGE ? NEIGHBOR : ORIGINAL,
            binding == FirstWrite.FOREIGN_RECEIVER ? different : destination, Instant.EPOCH)

        when:
        def result = send(frozen) { original ->
            TransportExchange.Result.builder(original).evidence(EVIDENCE)
                .uncertain(CompletableFuture.completedFuture(Optional.of(witnessed)))
        }

        then:
        0 * decoder._
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            result.continuation.isEmpty()
            result.handoff() instanceof HandoffEvidence.Unproven
            result.lateFirstWrite().toCompletableFuture().get(WAIT.toNanos(), TimeUnit.NANOSECONDS) ==
                (binding == FirstWrite.MATCHING ? Optional.of(witnessed) : Optional.empty())
            host.peer.requests().isEmpty()
        }

        where:
        binding << FirstWrite.values()
    }

    def 'a redirect can release a destination only for the original exchange'() {
        given:
        def decoder = Mock(SingleCallDecoder)
        def frozen = frozenWithDecoder(decoder)
        def evidence = TransportEvidence.builder().status(307).build()
        def headers = ReceivedHeaders.builder(RECEPTION).accept('Location', '/neighbor').build()
        def response = new RedirectResponse(redirect == Redirect.ORIGINAL ? ORIGINAL : NEIGHBOR,
            307, headers, utf8(''), evidence, RECEPTION)

        when:
        def result = send(frozen) { original ->
            TransportExchange.Result.builder(original).evidence(evidence).redirected(response)
        }

        then:
        0 * decoder._
        verifyAll {
            if (redirect == Redirect.ORIGINAL) {
                assert result.outcome() == new CallOutcome.Redirected(response)
            } else {
                assert result.outcome() instanceof CallOutcome.Uncertain
                assert result.outcome().evidence().transport().status() == Optional.of(307)
            }
            result.continuation.isEmpty()
            host.peer.requests().empty
        }

        where:
        redirect << Redirect.values()
    }

    private FrozenCall frozenWithDecoder(SingleCallDecoder decoder) {
        def frozen = host.client().prepare(host.request()).call()
        def route = frozen.decoding().route()
        def installed = frozen.input.plan()
        def plan = ProtocolPlan.builder(installed.registration(), installed.adapter())
            .batchOperations(installed.batchOperations()).toolNameLimit(installed.toolNameLimit())
            .routeSupport(route, installed.routeSupport(route)).projection(route, installed.projection(route))
            .decoder(route, { exchange -> decoder } as ProtocolDecoderFactory).build()
        def input = new SingleCallProjection.Input(plan, frozen.input.request(), frozen.input.generation(),
            frozen.input.tools(), frozen.input.history())
        def binding = new FrozenCall.Binding(frozen.description(), input, frozen.decoding())
        new FrozenCall(binding, frozen.request(), frozen.encoding, frozen.maximumBytes)
    }

    private CallResult send(FrozenCall frozen, Closure<TransportExchange.Result> reply) {
        def transport = Mock(ProtocolTransport)
        def ticket = Stub(TransportSubmission.Ticket)
        def transportExchange = Mock(TransportExchange)
        def attempt = Stub(SendOptions.Attempt) {
            exchange() >> ORIGINAL
        }
        def options = SendOptions.builder().window(host.time.original()).attempt(attempt).build()

        1 * transport.tryReserve(_) >> { TransportSubmission.OriginalAttempt original ->
            reservedAttempt = original
            Optional.of(ticket)
        }
        1 * transport.submit({ it.ticket().is(ticket) }) >> transportExchange
        1 * transportExchange.completion() >> {
            transportResult = reply.call(reservedAttempt)
            CompletableFuture.completedFuture(transportResult)
        }
        1 * transportExchange.close()
        0 * transport._

        new CallSender(transport, clock, PROFILE, observers).send(frozen, options)
    }

    private static TransportSubmission.OriginalAttempt copyAttempt(TransportSubmission.OriginalAttempt original) {
        def builder = TransportSubmission.OriginalAttempt.builder(PROFILE).exchange(original.exchange()).model(original.model()).route(original.route())
            .operation(original.operation()).destination(original.destination()).request(original.request())
            .window(original.window()).cancellation(original.cancellation()).retryAfterInspection(original.retryAfterInspection())
        original.preExecute().ifPresent { builder.preExecute(it) }
        original.notAfter().ifPresent { builder.notAfter(it) }
        builder.build()
    }

    private static TransportExchange.Received receipt(TransportSubmission.OriginalAttempt original, Evidence proof) {
        def boundary = ReceiveBoundary.open(ReceiveBoundary.Format.JSON, RECEPTION) { ReceiveBoundary.RecordDisposition.ACCEPT }
        boundary.acceptDecoded(utf8('"entry"').asReadOnlyBuffer())
        if (proof != Evidence.NO_EOF) boundary.finish()
        def builder = TransportExchange.Result.builder(original).receiveLedger(boundary).evidence(EVIDENCE)
        if (proof != Evidence.NO_EXECUTE) builder.executeEntered()
        if (proof != Evidence.NO_PROOF) builder.handoff(proof == Evidence.FOREIGN_PROOF ?
            new HandoffEvidence.Proven(NEIGHBOR, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH) : PROOF)
        builder.received()
    }
}
