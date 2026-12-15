package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.catalog.ModelCatalog;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.HandoffStopReason;
import org.libprunus.ai.outcome.ObservationProblem;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.BatchProtocol;
import org.libprunus.ai.protocol.ProtocolCompiler.CompiledProtocols;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.ProtocolTransport;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.ReceiveBoundary;

record BatchAssembly(
        ModelCatalog catalog,
        CompiledProtocols protocols,
        TransportConfiguration configuration,
        ProtocolTransport transport,
        BatchAttemptAuthority attempts,
        BatchReadAuthority reads,
        Clock clock,
        ConstructionBounds bounds) {

    BatchAssembly {
        require(catalog, "model catalog", DEFAULT);
        require(protocols, "compiled protocols", DEFAULT);
        require(configuration, "transport configuration", DEFAULT);
        require(transport, "protocol transport", DEFAULT);
        require(attempts, "batch attempt authority", DEFAULT);
        require(reads, "batch read authority", DEFAULT);
        require(clock, "clock", DEFAULT);
        requireBounds(bounds);
    }

    Optional<Profile> profile(ModelIdentity model, OperationRoute route) {
        return catalog.pinned(model).flatMap(description -> {
            for (ProtocolPlan plan : protocols.plans()) {
                if (!plan.model().equals(description.registration())
                        || !plan.endpoint().destination().equals(description.destination())
                        || !plan.adapter().equals(description.adapter())) {
                    continue;
                }
                RouteConstraints constraints = plan.model().routes().get(route);
                if (constraints != null && constraints.batch().isPresent()) {
                    return plan.batchProtocol(route).map(codec -> new Profile(plan, codec, constraints));
                }
            }
            return Optional.empty();
        });
    }

    Optional<Profile> profile(OriginalBatchStage original) {
        return profile(original.model(), original.route())
                .filter(profile -> profile.plan.endpoint().destination().equals(original.destination()));
    }

    int maximumMembers(Profile profile) {
        return Math.min(
                bounds.items(), profile.constraints().batch().orElseThrow().maximumMembers());
    }

    ExchangeRequest original(
            OriginalBatchStage original, AdmissionOperation operation, FrozenRequest request, BatchOptions options) {
        ExchangeId identity = new ExchangeId(UUID.randomUUID().toString());
        var builder = TransportSubmission.OriginalAttempt.builder(bounds())
                .exchange(identity)
                .model(original.model().key())
                .destination(original.destination())
                .route(original.route())
                .operation(operation)
                .request(request)
                .window(options.window())
                .cancellation(options.cancellation());
        options.copyCallValues(builder);
        return new ExchangeRequest(identity, builder);
    }

    TransportExchange.Result execute(TransportSubmission.OriginalAttempt request, ExchangeInput input) {
        var stop = stopBeforeHandoff(request);
        if (stop != null) {
            return stop;
        }
        Optional<TransportSubmission.Ticket> ticket;
        try {
            ticket = transport.tryReserve(request);
        } catch (RuntimeException failure) {
            DEFAULT.logRefusal(RefusalRule.FAILED, "batch ticket");
            return TransportExchange.Result.builder(request).stoppedBeforeHandoff(HandoffStopReason.ADMISSION);
        }
        if (ticket.isEmpty()) {
            stop = stopBeforeHandoff(request);
            return stop != null
                    ? stop
                    : TransportExchange.Result.builder(request).stoppedBeforeHandoff(HandoffStopReason.ADMISSION);
        }
        TransportExchange.@Nullable Result completed = null;
        try (var reserved = ticket.orElseThrow()) {
            var submission = TransportSubmission.builder(bounds)
                    .ticket(reserved)
                    .reception(input.reception)
                    .format(input.format)
                    .response(input.sink);
            try (var exchange = transport.submit(submission.build())) {
                var received = completion(exchange, request);
                if (received.belongsTo(request)
                        && (!(received.handoff() instanceof HandoffEvidence.Proven proof)
                                || request.exchange().equals(proof.exchange()))) {
                    completed = received;
                } else {
                    DEFAULT.logRefusal(RefusalRule.BINDING, "batch exchange");
                }
            }
        } catch (RuntimeException failure) {
            DEFAULT.logRefusal(RefusalRule.FAILED, "batch exchange");
            if (completed != null) {
                input.sink.cleanupFailed();
            }
        }
        return completed != null
                ? completed
                : TransportExchange.Result.builder(request)
                        .evidence(unknownEvidence())
                        .uncertain();
    }

    private TransportExchange.@Nullable Result stopBeforeHandoff(TransportSubmission.OriginalAttempt request) {
        if (request.cancellation().cancelled()) {
            return TransportExchange.Result.builder(request).stoppedBeforeHandoff(HandoffStopReason.CANCELLED);
        }
        var remaining = request.window().remaining();
        if (!remaining.total().isPositive()) {
            return TransportExchange.Result.builder(request)
                    .notStarted(TransportExchange.NotStartedReason.TOTAL_WINDOW_CLOSED);
        }
        if (remaining.start().filter(time -> !time.isPositive()).isPresent()
                || request.notAfter()
                        .filter(time -> !clock.instant().isBefore(time))
                        .isPresent()) {
            return TransportExchange.Result.builder(request)
                    .notStarted(TransportExchange.NotStartedReason.START_WINDOW_CLOSED);
        }
        return null;
    }

    private TransportExchange.Result completion(
            TransportExchange exchange, TransportSubmission.OriginalAttempt request) {
        var completion = exchange.completion().toCompletableFuture();
        Duration remaining = request.window().remaining().total();
        if (request.operation() == AdmissionOperation.RETRIEVAL
                && request.notAfter().isPresent()) {
            Duration untilDeadline =
                    Duration.between(clock.instant(), request.notAfter().orElseThrow());
            if (untilDeadline.compareTo(remaining) < 0) {
                remaining = untilDeadline;
            }
        }
        try {
            return completion.get(remaining.isPositive() ? remaining.toNanos() : 0L, TimeUnit.NANOSECONDS);
        } catch (TimeoutException failure) {
            DEFAULT.logRefusal(RefusalRule.WINDOW, "batch exchange completion");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            DEFAULT.logRefusal(RefusalRule.CANCELLATION, "batch exchange completion");
        } catch (ExecutionException failure) {
            throw new IllegalStateException("Batch exchange completion failed");
        }
        exchange.close();
        var stopped = completion.getNow(null);
        if (stopped == null) {
            throw new IllegalStateException("Original batch exchange completion is unavailable");
        }
        return stopped;
    }

    boolean expired(BatchOptions options, Optional<Instant> deadline) {
        var remaining = options.window().remaining();
        return !remaining.total().isPositive()
                || remaining.start().filter(time -> !time.isPositive()).isPresent()
                || deadline.filter(cutoff -> !clock().instant().isBefore(cutoff))
                        .isPresent();
    }

    static TransportEvidence unknownEvidence() {
        return TransportEvidence.builder()
                .problems(Set.of(ObservationProblem.TRANSPORT_UNKNOWN))
                .build();
    }

    record ExchangeRequest(ExchangeId identity, TransportSubmission.OriginalAttempt.Builder builder) {}

    interface Receiver extends TransportExchange.ResponseSink {

        default void cleanupFailed() {}
    }

    record ExchangeInput(ReceptionLimits reception, ReceiveBoundary.Format format, Receiver sink) {}

    record Profile(ProtocolPlan plan, BatchProtocol codec, RouteConstraints constraints) {}
}
