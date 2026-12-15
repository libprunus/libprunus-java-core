package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.core.bytes.Bytes;

public interface BatchAttemptAuthority {

    BatchAttemptClaim consume(BatchAttempt attempt);

    Reading read(OriginalBatchStage original);

    default Optional<DeletionHandoff> consumeDeletion(BatchObject object, ExchangeId exchange) {
        return Optional.empty();
    }

    interface DeletionHandoff {
        BatchObject object();

        ExchangeId exchange();

        boolean confirmAbsence(Bytes evidence);
    }

    sealed interface Reading {

        record Sent(BatchAttempt attempt) implements Reading {
            public Sent {
                require(attempt, "original batch attempt", DEFAULT);
            }
        }

        record NotHandedOff(Optional<BatchAttempt> attempt) implements Reading {
            public NotHandedOff {
                require(attempt, "original batch attempt", DEFAULT);
            }
        }

        record Unavailable() implements Reading {}
    }
}
