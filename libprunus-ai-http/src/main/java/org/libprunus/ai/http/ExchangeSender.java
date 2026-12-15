package org.libprunus.ai.http;

import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.libprunus.ai.admission.CallReservation;
import org.libprunus.ai.admission.ReservationOutcome;
import org.libprunus.ai.admission.SlotCoordinator;
import org.libprunus.ai.admission.SlotReading;
import org.libprunus.ai.admission.SlotReservation;
import org.libprunus.ai.credential.HandoffUse;
import org.libprunus.ai.http.SenderTicket.TicketState;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.HandoffStopReason;
import org.libprunus.ai.protocol.CallPolicy;
import org.libprunus.ai.protocol.ProtocolTransport;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;

final class ExchangeSender implements ProtocolTransport.Waiting {

    private enum State {
        OPEN,
        DRAINING,
        FORCING,
        CLOSING,
        TERMINATED
    }

    private final HttpClientAssembly assembly;
    private final Set<SenderTicket> issued = new HashSet<>();
    private final Map<HttpExchange, SenderTicket> active = new HashMap<>();
    private final Set<HttpExchange> observing = new HashSet<>();
    private volatile State state = State.OPEN;

    private ExchangeSender(HttpClientAssembly assembly) {
        this.assembly = assembly;
    }

    static ExchangeSender open(TransportConfiguration configuration) {
        var assembly = HttpClientAssembly.open(configuration);
        try {
            return new ExchangeSender(assembly);
        } catch (RuntimeException | Error failure) {
            assembly.close();
            throw failure;
        }
    }

    TransportConfiguration configuration() {
        return assembly.configuration();
    }

    @Override
    public synchronized Optional<TransportSubmission.Ticket> tryReserve(OriginalAttempt original) {
        org.libprunus.ai.construction.BuilderLifecycle.require(original, "original attempt", DEFAULT);
        if (state != State.OPEN || original.cancellation().cancelled()) {
            return Optional.empty();
        }
        var window = new SubmissionWindow(
                original, configuration().utc(), configuration().monotonicTime());
        var reservation = configuration().capacity().tryReserve();
        if (reservation.isEmpty()) {
            return Optional.empty();
        }
        return issue(original, reservation.get(), window);
    }

    @Override
    public Optional<TransportSubmission.Ticket> awaitReservation(OriginalAttempt original) throws InterruptedException {
        var pool = configuration().capacity();
        var window = new SubmissionWindow(
                original, configuration().utc(), configuration().monotonicTime());
        var registration = original.cancellation().onCancel(pool::wakeWaiters);
        try {
            var reservation = pool.awaitReservation(() -> {
                if (state != State.OPEN || original.cancellation().cancelled()) {
                    return 0L;
                }
                var balances = window.remaining();
                return SubmissionWindow.nanos(
                        SubmissionWindow.smaller(balances.start().orElse(balances.total()), balances.total()));
            });
            if (reservation.isEmpty()) {
                return Optional.empty();
            }
            synchronized (this) {
                return issue(original, reservation.get(), window);
            }
        } finally {
            registration.close();
        }
    }

    private Optional<TransportSubmission.Ticket> issue(
            OriginalAttempt original, CallReservation capacity, SubmissionWindow window) {
        try {
            if (state != State.OPEN
                    || original.cancellation().cancelled()
                    || window.clockStop().isPresent()
                    || !original.reserveOnce()) {
                capacity.close();
                return Optional.empty();
            }
            var ticket = new SenderTicket(this, original, window, capacity);
            issued.add(ticket);
            try {
                ticket.watchCancellation();
                if (ticket.state != TicketState.ISSUED) {
                    return Optional.empty();
                }
                ticket.arm();
            } catch (RuntimeException failure) {
                retire(ticket, TicketState.SPENT);
                throw failure;
            }
            return Optional.of(ticket);
        } catch (RuntimeException failure) {
            capacity.close();
            throw failure;
        }
    }

    @Override
    public TransportExchange submit(TransportSubmission submission) {
        return submit(submission, HttpRequestProducer.Method.FROZEN_REQUEST_METHOD);
    }

    TransportExchange submitHead(TransportSubmission submission) {
        return submit(submission, HttpRequestProducer.Method.HEAD);
    }

    private TransportExchange submit(TransportSubmission submission, HttpRequestProducer.Method method) {
        org.libprunus.ai.construction.BuilderLifecycle.require(submission, "transport submission", DEFAULT);
        var ticket = submission.requireTicket(SenderTicket.class);
        HttpExchange exchange;
        synchronized (this) {
            if (ticket.owner != this || ticket.state == TicketState.SPENT || ticket.state == TicketState.SUBMITTING) {
                return completed(
                        TransportExchange.Result.builder(ticket.original).mismatchedReservation());
            }
            if (ticket.state == TicketState.EXPIRED) {
                ticket.state = TicketState.SPENT;
                return completed(TransportExchange.Result.builder(ticket.original)
                        .notStarted(Objects.requireNonNull(ticket.expiryReason)));
            }
            if (ticket.state == TicketState.CANCELLED) {
                ticket.state = TicketState.SPENT;
                return completed(TransportExchange.Result.builder(ticket.original)
                        .stoppedBeforeHandoff(HandoffStopReason.CANCELLED));
            }
            issued.remove(ticket);
            ticket.state = TicketState.SUBMITTING;
            try {
                ticket.disarm();
            } catch (RuntimeException failure) {
                ticket.state = TicketState.SPENT;
                ticket.capacity.close();
                disposeIfDrained();
                return completed(TransportExchange.Result.builder(ticket.original)
                        .stoppedBeforeHandoff(HandoffStopReason.ADMISSION));
            }
            var endpoint = assembly.endpoint(ticket.original.destination());
            if (endpoint == null || !submission.fitsResponseParser(endpoint.maximumFields(), endpoint.maximumLine())) {
                retire(ticket, TicketState.SPENT);
                disposeIfDrained();
                return completed(TransportExchange.Result.builder(ticket.original)
                        .stoppedBeforeHandoff(HandoffStopReason.ADMISSION));
            }
            try {
                exchange = new HttpExchange(ticket, submission, endpoint, assembly);
            } catch (RuntimeException failure) {
                retire(ticket, TicketState.SPENT);
                disposeIfDrained();
                return completed(TransportExchange.Result.builder(ticket.original)
                        .stoppedBeforeHandoff(HandoffStopReason.ADMISSION));
            }
            active.put(exchange, ticket);
        }
        if (exchange.endpoint().endpoint().credentials().isPresent()) {
            try {
                Thread.startVirtualThread(() -> prepare(exchange, ticket, method));
            } catch (RuntimeException failure) {
                exchange.stopped(HandoffStopReason.ADMISSION);
            }
        } else {
            prepare(exchange, ticket, method);
        }
        return exchange;
    }

    private void prepare(HttpExchange exchange, SenderTicket ticket, HttpRequestProducer.Method method) {
        try {
            if (!eligible(exchange, ticket)) {
                return;
            }
            configuration().validateRequest(ticket.original.request(), method == HttpRequestProducer.Method.HEAD);
            var producer = HttpRequestProducer.create(ticket.original.request(), exchange.endpoint(), method);
            configuration()
                    .traceContextSource()
                    .flatMap(source -> source.forExchange(ticket.original.exchange()))
                    .ifPresent(trace -> {
                        configuration().validateTrace(trace);
                        producer.trace(trace);
                    });
            CallPolicy.apply(configuration().callPolicy().orElse(null), producer, ticket.original);
            exchange.prepare();
            if (!eligible(exchange, ticket)) {
                return;
            }
            var credentials = exchange.endpoint().endpoint().credentials();
            if (credentials.isEmpty()) {
                dispatch(exchange, ticket, producer);
                return;
            }
            producer.requireFreeCredentialField();
            HandoffUse.send(credentials.orElseThrow(), ticket.original.model(), material -> {
                try {
                    producer.prepareAuthorization(material);
                    dispatch(exchange, ticket, producer);
                    exchange.credentialHandoff.await(exchange, ticket.window);
                } finally {
                    producer.clearAuthorization();
                }
            });
            exchange.stopped(HandoffStopReason.CREDENTIALS);
        } catch (IllegalStateException failure) {
            exchange.stopped(HandoffStopReason.CREDENTIALS);
        } catch (RuntimeException failure) {
            exchange.stopped(HandoffStopReason.ADMISSION);
        }
    }

    private synchronized void dispatch(HttpExchange exchange, SenderTicket ticket, HttpRequestProducer producer) {
        exchange.prepareExecution();
        if (!eligible(exchange, ticket)) {
            return;
        }
        if (ticket.original.preExecute().isPresent()) {
            TransportSubmission.PreExecuteDecision decision;
            try {
                decision = ticket.original.preExecute().get().decide();
            } catch (RuntimeException failure) {
                decision = TransportSubmission.PreExecuteDecision.UNAVAILABLE;
            }
            if (!eligible(exchange, ticket)) {
                return;
            }
            switch (decision) {
                case CLOSED -> {
                    exchange.notStarted(TransportExchange.NotStartedReason.ATTEMPT_CLOSED);
                    return;
                }
                case UNAVAILABLE -> {
                    exchange.notStarted(TransportExchange.NotStartedReason.ATTEMPT_UNAVAILABLE);
                    return;
                }
                case null -> {
                    exchange.notStarted(TransportExchange.NotStartedReason.ATTEMPT_UNAVAILABLE);
                    return;
                }
                case ALLOW -> {}
            }
        }
        exchange.start(producer);
    }

    private synchronized boolean eligible(HttpExchange exchange, SenderTicket ticket) {
        if (exchange.isDone()) {
            return false;
        }
        if (!originalWriterOpen() || ticket.original.cancellation().cancelled()) {
            exchange.stopped(HandoffStopReason.CANCELLED);
            return false;
        }
        var clockStop = ticket.window.clockStop();
        if (clockStop.isPresent()) {
            exchange.notStarted(clockStop.get());
            return false;
        }
        if (!validSlot(exchange)) {
            exchange.stopped(HandoffStopReason.ADMISSION);
            return false;
        }
        return true;
    }

    boolean originalWriterOpen() {
        return switch (state) {
            case OPEN, DRAINING -> true;
            case FORCING, CLOSING, TERMINATED -> false;
        };
    }

    private boolean validSlot(HttpExchange exchange) {
        var slot = exchange.submission().slot();
        var registered = exchange.endpoint().endpoint().slotRegistration();
        if (slot.isEmpty()) {
            return registered.isEmpty();
        }
        var reservation = slot.get();
        var request = reservation.request();
        var original = exchange.original();
        if (!request.exchange().equals(original.exchange())
                || !request.destination().equals(original.destination())
                || original.notAfter().filter(request.windowEnd()::equals).isEmpty()
                || registered.filter(value -> !request.registeredWith(value)).isPresent()) {
            return false;
        }
        return configuration()
                .slotCoordinator()
                .map(coordinator -> exactHold(coordinator, reservation))
                .orElse(false);
    }

    private static boolean exactHold(SlotCoordinator coordinator, SlotReservation reservation) {
        return coordinator.held(reservation.request().slot().physical()) instanceof SlotReading.Held held
                && held.reservation().equals(reservation);
    }

    void exchangeCompleted(HttpExchange exchange, TransportExchange.Result result) {
        SenderTicket ticket;
        synchronized (this) {
            ticket = active.get(exchange);
        }
        if (ticket != null) {
            boolean nonhandoff = !result.executeEntered()
                    || result instanceof TransportExchange.StoppedBeforeHandoff
                            && result.handoff() instanceof HandoffEvidence.Unproven;
            try {
                if (nonhandoff && exchange.submission().slot().isPresent() && validSlot(exchange)) {
                    var slot = exchange.submission().slot().get();
                    configuration().slotCoordinator().ifPresent(coordinator -> coordinator.releaseNotHandedOff(slot));
                }
            } finally {
                synchronized (this) {
                    active.remove(exchange);
                    ticket.state = TicketState.SPENT;
                    ticket.capacity.finish(
                            nonhandoff
                                    ? ReservationOutcome.NOT_HANDED_OFF
                                    : result instanceof TransportExchange.Uncertain
                                            ? ReservationOutcome.UNKNOWN
                                            : ReservationOutcome.FINISHED);
                    disposeIfDrained();
                }
            }
        }
    }

    synchronized boolean tryTrackWatch(HttpExchange exchange) {
        return observing.size() < configuration().bounds().items() && observing.add(exchange);
    }

    synchronized void watchClosed(HttpExchange exchange) {
        observing.remove(exchange);
        disposeIfDrained();
    }

    @Override
    public synchronized void shutdown() {
        if (state == State.OPEN) {
            state = State.DRAINING;
            configuration().capacity().wakeWaiters();
        }
        disposeIfDrained();
    }

    private void disposeIfDrained() {
        if ((state == State.DRAINING || state == State.FORCING)
                && issued.isEmpty()
                && active.isEmpty()
                && observing.isEmpty()) {
            state = State.CLOSING;
            Thread.startVirtualThread(() -> {
                try {
                    assembly.close();
                    assembly.awaitWorkers();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    synchronized (this) {
                        completeTerminationIfClosed();
                        notifyAll();
                    }
                }
            });
        }
    }

    private void completeTerminationIfClosed() {
        if (state == State.CLOSING && assembly.isTerminated()) {
            state = State.TERMINATED;
        }
    }

    @Override
    public synchronized boolean isTerminated() {
        completeTerminationIfClosed();
        return state == State.TERMINATED;
    }

    @Override
    public synchronized boolean awaitTermination(Duration timeout) throws InterruptedException {
        long remaining = SubmissionWindow.nanos(timeout);
        long entered = System.nanoTime();
        while (!isTerminated() && remaining > 0) {
            NANOSECONDS.timedWait(this, remaining);
            remaining = SubmissionWindow.nanos(timeout) - (System.nanoTime() - entered);
        }
        return isTerminated();
    }

    @Override
    public void close() {
        Set<HttpExchange> exchanges = Set.of();
        Set<HttpExchange> watches = Set.of();
        synchronized (this) {
            if (state == State.OPEN || state == State.DRAINING) {
                state = State.FORCING;
                configuration().capacity().wakeWaiters();
                for (var ticket : new ArrayList<>(issued)) {
                    retire(ticket, TicketState.CANCELLED);
                }
                exchanges = Set.copyOf(active.keySet());
                watches = Set.copyOf(observing);
            }
        }
        exchanges.forEach(HttpExchange::close);
        watches.forEach(HttpExchange::closeWatch);
        synchronized (this) {
            disposeIfDrained();
        }
        try {
            awaitTermination(configuration().bounds().publicationCloseTimeout());
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        }
    }

    private static TransportExchange completed(TransportExchange.Result result) {
        return new CompletedExchange(CompletableFuture.completedStage(result));
    }

    private record CompletedExchange(CompletionStage<Result> completion) implements TransportExchange {
        @Override
        public void close() {}
    }

    synchronized void expire(SenderTicket ticket) {
        if (ticket.state == TicketState.ISSUED) {
            var stopped = ticket.window.clockStop();
            if (stopped.isPresent()) {
                ticket.expiryReason = stopped.get();
                retire(ticket, TicketState.EXPIRED);
                disposeIfDrained();
            } else {
                ticket.arm();
            }
        }
    }

    synchronized void abandon(SenderTicket ticket, TicketState terminal) {
        if (ticket.state == TicketState.ISSUED) {
            retire(ticket, terminal);
            disposeIfDrained();
        }
    }

    private void retire(SenderTicket ticket, TicketState terminal) {
        issued.remove(ticket);
        ticket.state = terminal;
        try {
            ticket.disarm();
        } finally {
            ticket.capacity.close();
        }
    }
}
