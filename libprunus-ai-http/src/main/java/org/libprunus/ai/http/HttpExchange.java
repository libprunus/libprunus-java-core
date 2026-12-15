package org.libprunus.ai.http;

import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static org.libprunus.ai.http.ExchangeCleanup.cancel;
import static org.libprunus.ai.http.ExchangeCleanup.discardEndpoint;

import java.io.InterruptedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.apache.hc.client5.http.async.AsyncExecRuntime;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.concurrent.FutureCallback;
import org.apache.hc.core5.http.MessageConstraintException;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.LargeResponsePermit;
import org.libprunus.ai.clock.CancellationRegistration;
import org.libprunus.ai.outcome.HandoffBasis;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.HandoffStopReason;
import org.libprunus.ai.outcome.ObservationProblem;
import org.libprunus.ai.outcome.ReceptionRefusal;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.ConnectionAuthorization;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;
import org.libprunus.ai.routing.FirstWriteFact;
import org.libprunus.ai.routing.FirstWriteWatch;
import org.libprunus.ai.wire.ReceiveBoundary.Limit;

final class HttpExchange implements TransportExchange {

    final CredentialHandoff credentialHandoff = new CredentialHandoff();
    private final ExchangeSender owner;
    private final OriginalAttempt original;
    private final TransportSubmission submission;
    private final HttpClientAssembly.BoundEndpoint endpoint;
    private final SubmissionWindow window;
    private final HttpResponseConsumer consumer;
    private final Context context = new Context(this);
    private final CompletableFuture<Result> completed = new CompletableFuture<>();
    private final CompletionStage<Result> completion = completed.minimalCompletionStage();
    private final EnumSet<ObservationProblem> problems = EnumSet.noneOf(ObservationProblem.class);
    private @Nullable Future<?> executeFuture;
    private @Nullable AsyncExecRuntime connectedRuntime;
    private @Nullable Future<?> timer;
    private @Nullable Future<?> idle;
    private long idleGeneration;
    private @Nullable Future<?> watchTimer;
    private @Nullable CancellationRegistration cancellation;
    private @Nullable FirstWriteWatch watch;
    private @Nullable CompletableFuture<Optional<FirstWriteFact>> lateFirstWrite;
    private @Nullable Instant startedAt;
    private HandoffEvidence handoff = new HandoffEvidence.Unproven();
    private boolean executeEntered;
    private volatile boolean terminal;
    private boolean authorityRefused;
    private @Nullable Limit limit;

    HttpExchange(
            SenderTicket ticket,
            TransportSubmission submission,
            HttpClientAssembly.BoundEndpoint endpoint,
            HttpClientAssembly assembly) {
        this.owner = ticket.owner;
        this.original = ticket.original;
        this.submission = submission;
        this.endpoint = endpoint;
        this.window = ticket.window;
        consumer = HttpResponseConsumer.open(this, assembly);
    }

    OriginalAttempt original() {
        return original;
    }

    TransportSubmission submission() {
        return submission;
    }

    HttpClientAssembly.BoundEndpoint endpoint() {
        return endpoint;
    }

    TransportConfiguration configuration() {
        return owner.configuration();
    }

    boolean isDone() {
        return terminal;
    }

    void prepare() {
        var registration = original.cancellation().onCancel(this::close);
        synchronized (this) {
            if (terminal) {
                registration.close();
                return;
            }
            cancellation = registration;
        }
        var observer = configuration().firstWriteObservation();
        if (observer.isPresent() && owner.tryTrackWatch(this)) {
            boolean attached = false;
            try {
                var offered = observer.get().watchFirstWrite(original.exchange(), this::firstWrite);
                if (offered.isPresent()) {
                    trackWatch(offered.get());
                    attached = true;
                }
            } finally {
                if (!attached) {
                    owner.watchClosed(this);
                }
            }
        }
    }

    private void trackWatch(FirstWriteWatch attached) {
        synchronized (this) {
            if (!terminal) {
                watch = attached;
                watchTimer = schedule(this::closeWatch, window.remaining().total());
                return;
            }
        }
        try {
            attached.close();
        } finally {
            owner.watchClosed(this);
        }
    }

    void start(HttpRequestProducer producer) {
        try {
            synchronized (this) {
                if (terminal) {
                    return;
                }
                executeEntered = true;
                executeFuture = endpoint.client().execute(producer, consumer, context, new FutureCallback<>() {
                    @Override
                    public void completed(Void unused) {
                        received(false);
                    }

                    @Override
                    public void failed(Exception failure) {
                        failedExchange(failure, false);
                    }

                    @Override
                    public void cancelled() {
                        finish(HttpExchange.this::uncertain, false);
                    }
                });
                if (terminal) {
                    cancel(executeFuture, true);
                }
            }
        } catch (RuntimeException failure) {
            failedExchange(failure, false);
        }
    }

    void attachConnectedRuntime(AsyncExecRuntime runtime) throws InterruptedIOException {
        if (terminal) {
            throw new InterruptedIOException("Exchange is closed");
        }
        connectedRuntime = runtime;
    }

    synchronized void prepareExecution() {
        if (!terminal) {
            startedAt = configuration().utc().instant();
            armDeadline();
        }
    }

    private void armDeadline() {
        cancel(timer, false);
        var remaining = window.remaining();
        Duration delay = remaining.total();
        if (handoff instanceof HandoffEvidence.Unproven && remaining.start().isPresent()) {
            delay = SubmissionWindow.smaller(delay, remaining.start().get());
        }
        timer = schedule(this::deadline, delay);
    }

    private Future<?> schedule(Runnable action, Duration delay) {
        return configuration().scheduler().schedule(action, SubmissionWindow.nanos(delay), NANOSECONDS);
    }

    private void deadline() {
        NotStartedReason reason;
        synchronized (this) {
            if (terminal) {
                return;
            }
            var remaining = window.remaining();
            if (!remaining.total().isZero()
                    && (handoff instanceof HandoffEvidence.Proven
                            || remaining.start().filter(Duration::isZero).isEmpty())) {
                armDeadline();
                return;
            }
            boolean startClosed = remaining.start().filter(Duration::isZero).isPresent();
            reason = startClosed ? NotStartedReason.START_WINDOW_CLOSED : NotStartedReason.TOTAL_WINDOW_CLOSED;
            if (executeEntered && handoff instanceof HandoffEvidence.Unproven) {
                problems.add(ObservationProblem.START_UNPROVEN);
            }
        }
        finish(
                result -> executeEntered
                        ? uncertain(result.interrupted(Interruption.DEADLINE))
                        : result.notStarted(reason),
                true);
    }

    void bodyProgress() {
        suspendBodyIdle();
        long generation = idleGeneration;
        idle = schedule(() -> bodyIdle(generation), submission.reception().bodyIdle());
    }

    void suspendBodyIdle() {
        idleGeneration++;
        cancel(idle, false);
        idle = null;
    }

    private void bodyIdle(long generation) {
        finish(this::uncertain, true, () -> {
            if (generation != idleGeneration) {
                return false;
            }
            if (!original.window().remaining().total().isZero()) {
                problems.add(ObservationProblem.BODY_IDLE);
            }
            return true;
        });
    }

    void responseObserved(Instant time) {
        if (!terminal) {
            if (handoff instanceof HandoffEvidence.Unproven) {
                handoff = new HandoffEvidence.Proven(original.exchange(), HandoffBasis.TRUSTED_RESPONSE, time);
                credentialHandoff.resolved();
                armDeadline();
            }
            bodyProgress();
        }
    }

    private void firstWrite(FirstWriteFact fact) {
        CompletableFuture<Optional<FirstWriteFact>> observation;
        synchronized (this) {
            if (watch == null
                    || !executeEntered
                    || handoff instanceof HandoffEvidence.Proven
                    || startedAt == null
                    || fact.observedAt().isBefore(startedAt)
                    || !original.exchange().equals(fact.exchange())
                    || !original.destination().equals(fact.destination())
                    || window.remaining().total().isZero()) {
                return;
            }
            handoff = new HandoffEvidence.Proven(
                    original.exchange(), HandoffBasis.VERIFIED_FIRST_WRITE, fact.observedAt());
            credentialHandoff.resolved();
            observation = lateFirstWrite;
            lateFirstWrite = null;
            if (!terminal) {
                armDeadline();
            }
        }
        if (observation != null) {
            observation.complete(Optional.of(fact));
        }
    }

    void closeWatch() {
        FirstWriteWatch current;
        CompletableFuture<Optional<FirstWriteFact>> observation;
        synchronized (this) {
            current = watch;
            watch = null;
            observation = lateFirstWrite;
            lateFirstWrite = null;
            cancel(watchTimer, false);
        }
        if (current != null) {
            try {
                current.close();
            } finally {
                owner.watchClosed(this);
                if (observation != null) {
                    observation.complete(Optional.empty());
                }
            }
        }
    }

    synchronized void recordAuthorityRefusal(ConnectionAuthorization.@Nullable Refusal refusal) {
        if (!authorityRefused && refusal != null) refusal.record();
        authorityRefused = true;
    }

    boolean writerEligible() {
        if (isDone()) {
            return false;
        }
        if (original.cancellation().cancelled() || window.clockStop().isPresent() || !owner.originalWriterOpen()) {
            finish(this::uncertain, false);
            return false;
        }
        return !isDone();
    }

    void problem(ReceptionRefusal refusal) {
        switch (refusal) {
            case HEADER_COUNT -> limit = Limit.HEADERS;
            case PARSER -> limit = Limit.PARSER;
            case CONTENT_CODING, STATUS -> {}
        }
        refusal.recordIn(problems);
    }

    void problem(ObservationProblem problem) {
        problems.add(problem);
    }

    void notStarted(NotStartedReason reason) {
        finish(result -> result.notStarted(reason), false);
    }

    void stopped(HandoffStopReason reason) {
        finish(result -> result.stoppedBeforeHandoff(reason), false, () -> !executeEntered);
    }

    private void received(boolean cancelExecute) {
        finish(
                result -> consumer.redirectResponse(resultEvidence())
                        .<Result>map(result::redirected)
                        .orElseGet(result::received),
                cancelExecute);
    }

    boolean mayReceiveBody() {
        return !terminal
                && !original.cancellation().cancelled()
                && !original.window().remaining().total().isZero();
    }

    void responseBodyFailed(Exception failure) {
        failedExchange(failure, true);
    }

    private void failedExchange(Exception failure, boolean cancelExecute) {
        boolean authorityRefused;
        boolean sinkStopped;
        synchronized (this) {
            authorityRefused = this.authorityRefused;
            sinkStopped = consumer.stoppedBySink();
            if (failure instanceof MessageConstraintException) {
                problem(ReceptionRefusal.PARSER);
            } else if (!authorityRefused && !sinkStopped && problems.isEmpty()) {
                problems.add(ObservationProblem.TRANSPORT_UNKNOWN);
            }
        }
        if (authorityRefused) {
            finish(
                    result -> handoff instanceof HandoffEvidence.Unproven
                            ? result.stoppedBeforeHandoff(HandoffStopReason.AUTHORITY)
                            : uncertain(result),
                    cancelExecute);
        } else if (sinkStopped) {
            received(cancelExecute);
        } else {
            finish(this::uncertain, cancelExecute);
        }
    }

    private TransportEvidence resultEvidence() {
        var evidence = TransportEvidence.builder();
        consumer.addEvidence(evidence);
        return evidence.problems(problems).build();
    }

    private void finish(Function<ResultBuilder, Result> variant, boolean cancelExecute) {
        finish(variant, cancelExecute, () -> true);
    }

    private void finish(Function<ResultBuilder, Result> variant, boolean cancelExecute, BooleanSupplier claim) {
        Result result;
        Future<?> pending;
        LargeResponsePermit permit;
        AsyncExecRuntime runtime;
        CancellationRegistration registered;
        synchronized (this) {
            if (terminal || !claim.getAsBoolean()) {
                return;
            }
            terminal = true;
            cancel(timer, false);
            suspendBodyIdle();
            registered = cancellation;
            result = result(variant);
            permit = consumer.releaseResponse();
            pending = executeFuture;
            runtime = connectedRuntime;
            connectedRuntime = null;
        }
        try {
            if (registered != null) {
                registered.close();
            }
        } finally {
            try {
                if (cancelExecute) {
                    discardEndpoint(runtime, pending);
                }
            } finally {
                credentialHandoff.resolved();
                try {
                    try {
                        LargeResponsePermit.release(permit);
                    } finally {
                        owner.exchangeCompleted(this, result);
                    }
                } finally {
                    try {
                        if (!(result instanceof Uncertain)) closeWatch();
                    } finally {
                        completed.complete(result);
                    }
                }
            }
        }
    }

    private Result result(Function<ResultBuilder, Result> variant) {
        try {
            return variant.apply(resultBuilder().evidence(resultEvidence()));
        } catch (RuntimeException failure) {
            problems.add(ObservationProblem.TRANSPORT_UNKNOWN);
            return resultBuilder()
                    .evidence(TransportEvidence.builder().problems(problems).build())
                    .uncertain();
        }
    }

    private ResultBuilder resultBuilder() {
        var builder = Result.builder(original).handoff(handoff);
        if (limit != null) builder.limit(limit);
        if (executeEntered) builder.executeEntered();
        var boundary = consumer.boundary();
        if (boundary != null) builder.receiveLedger(boundary);
        return builder;
    }

    private Uncertain uncertain(ResultBuilder result) {
        if (!executeEntered
                || watch == null
                || handoff instanceof HandoffEvidence.Proven
                || window.remaining().total().isZero()) {
            return result.uncertain();
        }
        var observation = new CompletableFuture<Optional<FirstWriteFact>>();
        lateFirstWrite = observation;
        return result.uncertain(observation);
    }

    @Override
    public CompletionStage<Result> completion() {
        return completion;
    }

    @Override
    public void close() {
        finish(
                result -> executeEntered
                        ? uncertain(result.interrupted(
                                window.remaining().total().isZero() ? Interruption.DEADLINE : Interruption.CANCELLED))
                        : result.stoppedBeforeHandoff(HandoffStopReason.CANCELLED),
                true);
    }

    static final class Context extends HttpClientContext {

        final HttpExchange exchange;

        Context(HttpExchange exchange) {
            this.exchange = exchange;
        }
    }
}
