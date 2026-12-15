package org.libprunus.ai.client

import static org.libprunus.ai.client.fixture.ClientWindow.WAIT
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSource
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.ai.outcome.*
import org.libprunus.ai.protocol.CallPolicy
import org.libprunus.ai.protocol.ProtocolTransport
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.protocol.TransportSubmission
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Field
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Policy
import org.libprunus.ai.routing.FirstWriteFact
import spock.lang.AutoCleanup
import spock.lang.Specification

class CallSenderSpec extends Specification {
    private enum Availability { ORDINARY_TRANSPORT, NO_CAPACITY, RESERVATION_ERROR, INTERRUPTED }
    private enum StopCause { CLIENT, CANCELLATION, START, DEADLINE }
    private enum Completion {
        FAILED_FUTURE(false), SUBMISSION_ERROR(false), CLOSED_START(true),
        LATE_UNCERTAIN(true), LATE_NEIGHBOR_FACT(true), LATE_NEIGHBOR_RECEIVER(true),
        LATE_NEIGHBOR_ATTEMPT(true), LATE_NO_WRITE(true)

        final boolean windowClosed

        Completion(boolean windowClosed) { this.windowClosed = windowClosed }
    }
    private final workers = Executors.newSingleThreadExecutor()
    private final observers = new ObservationDelivery(workers, 1)
    private final clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def cleanup() {
        workers.shutdownNow()
        assert workers.awaitTermination(WAIT.toNanos(), TimeUnit.NANOSECONDS): 'Stopping call observation worker'
    }

    def 'the #operation attempt carries the supplied call policy and values without changing the request headers'() {
        given:
        def transport = Mock(ProtocolTransport)
        def sender = new CallSender(transport, clock, PROFILE, observers)
        def call = host.client(counting: true).prepare(host.request()).call()
        def policy = new Policy<String>(Field, PROFILE, { String value, CallPolicy.Sink<Field> sink ->
            sink.put(Field.ACCOUNT, value)
        })
        def values = 'account-value'
        def options = SendOptions.builder().window(host.time.original()).callValues(policy, values).build()
        def attempts = []

        when:
        def outcome = (operation == AdmissionOperation.SINGLE ? sender.send(call, options) : sender.count(call, options)).outcome()

        then:
        1 * transport.tryReserve(_) >> { TransportSubmission.OriginalAttempt proposed ->
            attempts << proposed
            Optional.empty()
        }
        0 * transport._
        verifyAll {
            outcome == expected
            attempts.size() == 1
            def attempt = attempts.first()
            attempt.operation() == operation
            attempt.@offered.policy().is(policy)
            attempt.@offered.values().is(values)
            attempt.request().headers().empty
        }

        where:
        operation                            || expected
        AdmissionOperation.SINGLE            || new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
        AdmissionOperation.INPUT_TOKEN_COUNT || new InputTokenCountOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
    }

    def 'closed admission, cancellation and expired start bounds stop before requesting transport capacity'() {
        given:
        def transport = Mock(ProtocolTransport)
        def sender = new CallSender(transport, clock, PROFILE, observers)
        def deadline = stopCause == StopCause.DEADLINE ? Instant.EPOCH : Instant.EPOCH.plus(WAIT)
        def call = host.client().prepare(host.request(notAfter: deadline)).call()
        def cancellation = CancellationSource.create()
        if (stopCause == StopCause.CLIENT) sender.stopAdmission()
        if (stopCause == StopCause.CANCELLATION) cancellation.cancel()
        def remaining = CallWindow.Remaining.builder().total(WAIT)
            .start(stopCause == StopCause.START ? Duration.ZERO : WAIT).build()
        def options = SendOptions.builder().window(CallWindow.following { remaining })
            .cancellation(cancellation.signal()).build()

        when:
        def result = sender.send(call, options)

        then:
        0 * transport._
        verifyAll {
            result.outcome() == expected
            result.handoff() instanceof HandoffEvidence.Unproven
            result.continuation.isEmpty()
            host.peer.requests().empty
        }

        where:
        stopCause              || expected
        StopCause.CLIENT       || new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.CLIENT_CLOSED)
        StopCause.CANCELLATION || new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.CANCELLED)
        StopCause.START        || new CallOutcome.NotStarted()
        StopCause.DEADLINE     || new CallOutcome.NotStarted()
    }

    def 'a wait request cannot submit after transport reservation is unavailable'() {
        given:
        ProtocolTransport transport = availability == Availability.ORDINARY_TRANSPORT ? Mock(ProtocolTransport) : Mock(ProtocolTransport.Waiting)
        def sender = new CallSender(transport, clock, PROFILE, observers)
        def call = host.client().prepare(host.request()).call()
        def options = SendOptions.builder().window(host.time.original()).capacity(SendOptions.Capacity.WAIT).build()
        int expectedCalls = availability == Availability.ORDINARY_TRANSPORT ? 0 : 1

        when:
        def result = sender.send(call, options)
        boolean interrupted = Thread.interrupted()

        then:
        expectedCalls * transport.awaitReservation(_) >> {
            if (availability == Availability.RESERVATION_ERROR) throw new IllegalStateException('Reservation unavailable')
            if (availability == Availability.INTERRUPTED) throw new InterruptedException('Reservation interrupted')
            Optional.empty()
        }
        0 * transport._
        verifyAll {
            result.outcome() == new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
            result.handoff() instanceof HandoffEvidence.Unproven
            result.continuation.isEmpty()
            interrupted == (availability == Availability.INTERRUPTED)
            host.peer.requests().empty
        }

        cleanup:
        Thread.interrupted()

        where:
        availability << Availability.values()
    }

    def 'after reservation the original ticket closes and only settled transport evidence can establish a stop'() {
        given:
        def transport = Mock(ProtocolTransport)
        def sender = new CallSender(transport, clock, PROFILE, observers)
        def call = host.client().prepare(host.request()).call()
        def completion = new CompletableFuture<TransportExchange.Result>()
        def late = new CompletableFuture<Optional<FirstWriteFact>>()
        def reservations = []
        def closed = []
        def windows = new java.util.concurrent.atomic.AtomicInteger()
        def window = CallWindow.following {
            def afterReservation = windows.getAndIncrement() != 0
            def total = afterReservation && started.windowClosed ? Duration.ZERO : WAIT
            CallWindow.Remaining.builder().total(total).build()
        }
        def options = SendOptions.builder().window(window).build()
        def ticket = { closed.add('ticket') } as TransportSubmission.Ticket

        when:
        def result = sender.send(call, options)
        def original = reservations.first()
        def foreign = new ExchangeId('neighbor')
        def receiver = original.destination()
        def witness = new FirstWriteFact(started == Completion.LATE_NEIGHBOR_FACT ? foreign : result.exchange(),
            started == Completion.LATE_NEIGHBOR_RECEIVER ?
                new DestinationBinding(receiver.endpoint(), new ReceiverId('neighbor'), receiver.account()) : receiver, Instant.EPOCH)
        if (started == Completion.LATE_NO_WRITE) {
            completion.complete(TransportExchange.Result.builder(original)
                .notStarted(TransportExchange.NotStartedReason.TOTAL_WINDOW_CLOSED))
        } else if (started.windowClosed && started != Completion.CLOSED_START) {
            def observed = started == Completion.LATE_NEIGHBOR_ATTEMPT ? TransportSubmission.OriginalAttempt.builder(PROFILE)
                .exchange(foreign).model(original.model()).route(original.route()).operation(original.operation()).destination(original.destination())
                .request(original.request()).window(original.window()).cancellation(original.cancellation()).build() : original
            completion.complete(TransportExchange.Result.builder(observed).uncertain(late))
            late.complete(Optional.of(witness))
        }

        then:
        1 * transport.tryReserve(_) >> { TransportSubmission.OriginalAttempt proposed ->
            reservations.add(proposed)
            Optional.of(ticket)
        }
        1 * transport.submit(_) >> {
            if (started == Completion.SUBMISSION_ERROR) throw new IllegalStateException('Submission response unavailable')
            if (started == Completion.FAILED_FUTURE) completion.completeExceptionally(new IllegalStateException('Observation unavailable'))
            [completion: { completion }, close: {
                closed.add('exchange')
                if (started == Completion.CLOSED_START) completion.complete(TransportExchange.Result.builder(reservations.first())
                    .notStarted(TransportExchange.NotStartedReason.START_WINDOW_CLOSED))
            }] as TransportExchange
        }
        0 * transport._
        verifyAll {
            if (started == Completion.CLOSED_START) {
                assert result.outcome() == new CallOutcome.NotStarted()
            } else {
                assert result.outcome() instanceof CallOutcome.Uncertain
                assert result.outcome().evidence().transport().problems() == Set.of(ObservationProblem.TRANSPORT_UNKNOWN)
            }
            closed.count('ticket') == 1
            closed.count('exchange') == closeCount
            result.continuation.isEmpty()
            result.handoff() instanceof HandoffEvidence.Unproven
            result.lateFirstWrite().toCompletableFuture().get(WAIT.toNanos(), TimeUnit.NANOSECONDS) ==
                (started == Completion.LATE_UNCERTAIN ? Optional.of(witness) : Optional.empty())
            host.peer.requests().empty
        }

        where:
        started                            || closeCount
        Completion.FAILED_FUTURE           || 1
        Completion.SUBMISSION_ERROR        || 0
        Completion.CLOSED_START            || 2
        Completion.LATE_UNCERTAIN           || 2
        Completion.LATE_NEIGHBOR_FACT       || 2
        Completion.LATE_NEIGHBOR_RECEIVER   || 2
        Completion.LATE_NEIGHBOR_ATTEMPT    || 2
        Completion.LATE_NO_WRITE             || 2
    }
}
