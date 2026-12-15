package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*

import java.time.Duration
import java.util.concurrent.CompletableFuture
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSource
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.protocol.ProtocolTransport
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.protocol.TransportSubmission
import spock.lang.Specification

class BatchTransportCompletionIntegrationSpec extends Specification {
    def 'an expired start subwindow leaves batch upload authority and transport untouched'() {
        given:
        def fixture = new BatchTestData()
        def sender = Mock(ProtocolTransport)
        def client = fixture.open(true, fixture.bounds, Optional.of(sender)).batch()
        def stage = fixture.uploadStage()
        def window = CallWindow.following {
            CallWindow.Remaining.builder().total(WINDOW).start(Duration.ZERO).build()
        }

        when:
        def result = client.upload(stage, BatchOptions.builder().window(window).build())

        then:
        0 * sender.tryReserve(_)
        0 * sender.submit(_)
        verifyAll {
            result.outcome() == new BatchSubmission.NotStarted()
            result.handoff() instanceof HandoffEvidence.Unproven
            fixture.authority.consumeCalls.get() == 0
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "an upload stopped at reservation by #stop leaves the attempt unconsumed"() {
        given:
        def fixture = new BatchTestData()
        def cancellation = CancellationSource.create()
        def sender = Mock(ProtocolTransport)
        def client = fixture.open(true, fixture.bounds, Optional.of(sender)).batch()
        def stage = fixture.uploadStage()

        when:
        def result = client.upload(stage, fixture.options(cancellation.signal()))

        then:
        result.outcome() == expected
        result.handoff() == new HandoffEvidence.Unproven()
        fixture.authority.consumeCalls.get() == 0
        fixture.peer.requests().empty
        1 * sender.tryReserve(_) >> {
            switch (stop) {
                case ReservationStop.REFUSED -> throw new IllegalStateException('Reservation failed')
                case ReservationStop.NO_CAPACITY -> Optional.empty()
                case ReservationStop.CANCELLED -> {
                    cancellation.cancel()
                    yield Optional.empty()
                }
                case ReservationStop.EXPIRED -> {
                    fixture.clock.advance(WINDOW)
                    yield Optional.empty()
                }
            }
        }
        0 * sender.submit(_)

        cleanup:
        fixture?.close()

        where:
        stop                      || expected
        ReservationStop.REFUSED   || new BatchSubmission.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
        ReservationStop.NO_CAPACITY || new BatchSubmission.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
        ReservationStop.CANCELLED || new BatchSubmission.StoppedBeforeHandoff(HandoffStopReason.CANCELLED)
        ReservationStop.EXPIRED   || new BatchSubmission.NotStarted()
    }

    def "an upload reports uncertainty and closes its reservation on #defect"() {
        given:
        def fixture = new BatchTestData()
        def sender = Mock(ProtocolTransport)
        def exchange = Mock(TransportExchange)
        def ticket = Mock(TransportSubmission.Ticket)
        def stage = fixture.uploadStage('17', Optional.of(NOW.plusSeconds(4)))
        def client = fixture.open(true, fixture.bounds, Optional.of(sender)).batch()
        TransportSubmission.OriginalAttempt original

        when:
        def result = client.upload(stage, fixture.options())

        then:
        result.outcome() instanceof BatchSubmission.Uncertain
        result.handoff() == new HandoffEvidence.Unproven()
        result.outcome().evidence().problems().contains(ObservationProblem.TRANSPORT_UNKNOWN) == defect.boundaryFailure
        fixture.authority.consumeCalls.get() == 0
        fixture.peer.requests().empty
        1 * sender.tryReserve(_) >> { TransportSubmission.OriginalAttempt request ->
            original = request
            Optional.of(ticket)
        }
        1 * sender.submit(_) >> {
            if (defect == CompletionDefect.SUBMIT_FAILURE) {
                throw new IllegalStateException('Submission failed')
            }
            exchange
        }
        (defect == CompletionDefect.SUBMIT_FAILURE ? 0 : 1) * exchange.completion() >> {
            if (defect == CompletionDefect.FUTURE_FAILED) {
                return CompletableFuture.failedFuture(new IllegalStateException('Completion evidence unavailable'))
            }
            def supplied = switch (defect) {
                case CompletionDefect.WRONG_EXCHANGE -> copyOriginal(original, fixture).exchange(new ExchangeId('other-exchange')).build()
                case CompletionDefect.WRONG_CUTOFF -> copyOriginal(original, fixture).notAfter(NOW.plusSeconds(5)).build()
                case CompletionDefect.UNENTERED, CompletionDefect.MISSING_HEAD, CompletionDefect.WRONG_PROOF -> original
                case CompletionDefect.SUBMIT_FAILURE, CompletionDefect.FUTURE_FAILED -> throw new AssertionError(defect)
            }
            def resultBuilder = TransportExchange.Result.builder(supplied)
            if (defect != CompletionDefect.UNENTERED) {
                resultBuilder.executeEntered()
            }
            if (defect == CompletionDefect.WRONG_PROOF) resultBuilder.handoff(
                new HandoffEvidence.Proven(new ExchangeId('neighbor'), HandoffBasis.TRUSTED_RESPONSE, NOW))
            CompletableFuture.completedFuture(resultBuilder.received())
        }
        (defect == CompletionDefect.SUBMIT_FAILURE ? 0 : 1) * exchange.close()
        1 * ticket.close()

        cleanup:
        fixture?.close()

        where:
        defect << CompletionDefect.values()
    }

    def 'a timed out exchange accepts an original close receipt or leaves the upload uncertain without another send'() {
        given:
        def fixture = new BatchTestData()
        def sender = Mock(ProtocolTransport)
        def exchange = Mock(TransportExchange)
        def ticket = Mock(TransportSubmission.Ticket)
        def client = fixture.open(true, fixture.bounds, Optional.of(sender)).batch()
        def stage = fixture.uploadStage()
        def closed = new java.util.concurrent.atomic.AtomicBoolean()
        def window = CallWindow.following {
            CallWindow.Remaining.builder().total(closed.get() ? Duration.ZERO : WINDOW).build()
        }
        def completion = new CompletableFuture<TransportExchange.Result>()
        TransportSubmission.OriginalAttempt original

        when:
        def result = client.upload(stage, BatchOptions.builder().window(window).build())

        then:
        1 * sender.tryReserve(_) >> { TransportSubmission.OriginalAttempt request ->
            original = request
            Optional.of(ticket)
        }
        1 * sender.submit(_) >> { closed.set(true); exchange }
        0 * sender.submit(_)
        1 * exchange.completion() >> completion
        2 * exchange.close() >> {
            if (proved) completion.complete(TransportExchange.Result.builder(original)
                .notStarted(TransportExchange.NotStartedReason.TOTAL_WINDOW_CLOSED))
        }
        1 * ticket.close()
        verifyAll {
            result.handoff() instanceof HandoffEvidence.Unproven
            if (proved) {
                assert result.outcome() == new BatchSubmission.NotStarted()
            } else {
                assert result.outcome() instanceof BatchSubmission.Uncertain
                assert result.outcome().evidence().problems().contains(ObservationProblem.TRANSPORT_UNKNOWN)
            }
            fixture.authority.consumeCalls.get() == 0
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        proved << [true, false]
    }

    private static TransportSubmission.OriginalAttempt.Builder copyOriginal(TransportSubmission.OriginalAttempt original,
                                                                              BatchTestData fixture) {
        TransportSubmission.OriginalAttempt.builder(fixture.bounds).exchange(original.exchange()).model(original.model()).route(original.route())
            .operation(original.operation()).destination(original.destination()).request(original.request()).window(original.window())
            .cancellation(original.cancellation()).notAfter(original.notAfter().orElseThrow())
    }

    private enum ReservationStop {
        REFUSED, NO_CAPACITY, CANCELLED, EXPIRED
    }

    private enum CompletionDefect {
        WRONG_EXCHANGE(true), WRONG_CUTOFF(true), WRONG_PROOF(true), SUBMIT_FAILURE(true), FUTURE_FAILED(true),
        UNENTERED(false), MISSING_HEAD(false)

        final boolean boundaryFailure

        CompletionDefect(boolean boundaryFailure) {
            this.boundaryFailure = boundaryFailure
        }
    }
}
