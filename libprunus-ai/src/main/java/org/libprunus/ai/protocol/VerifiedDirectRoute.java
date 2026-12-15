package org.libprunus.ai.protocol;

import java.net.URI;
import java.util.Objects;
import java.util.Optional;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.outcome.ObservedProcessing;
import org.libprunus.ai.outcome.ProcessingEvidenceBasis;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;
import org.libprunus.core.annotation.NotApi;

public final class VerifiedDirectRoute {

    @FunctionalInterface
    public interface Deployment {
        Optional<RankPool> rankPool(ModelIdentity model, OperationRoute route);
    }

    public record RankPool(
            ModelRegistration model,
            OperationRoute route,
            URI origin,
            DestinationBinding destination,
            String serverBuild,
            ExchangeEvidence evidence) {
        public RankPool {
            Objects.requireNonNull(model);
            Objects.requireNonNull(route);
            Objects.requireNonNull(origin);
            Objects.requireNonNull(destination);
            Objects.requireNonNull(serverBuild);
            Objects.requireNonNull(evidence);
        }
    }

    @FunctionalInterface
    public interface ExchangeEvidence {
        Optional<ProcessingFact> read(OriginalAttempt original);
    }

    public record ProcessingFact(
            OriginalAttempt original, DestinationBinding receiver, ObservedProcessing.Verified processing) {
        public ProcessingFact {
            Objects.requireNonNull(original);
            Objects.requireNonNull(receiver);
            Objects.requireNonNull(processing);
        }
    }

    private final RankPool pool;

    VerifiedDirectRoute(RankPool pool) {
        this.pool = pool;
    }

    @NotApi
    public Optional<ObservedProcessing.Verified> processing(OriginalAttempt original) {
        if (original.operation() != AdmissionOperation.SINGLE
                || !pool.route().equals(original.route())
                || !pool.destination().equals(original.destination())) {
            return Optional.empty();
        }
        return pool.evidence()
                .read(original)
                .filter(fact ->
                        fact.original() == original && pool.destination().equals(fact.receiver()))
                .map(ProcessingFact::processing)
                .filter(fact -> fact.basis() == ProcessingEvidenceBasis.TRUSTED_RESPONSE
                        || pool.route().processing().equals(fact.actual()));
    }
}
