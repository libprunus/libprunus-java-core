package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import java.util.Optional;
import org.libprunus.ai.identity.BatchStageId;

public record FileCreationStage(BatchStageId id, Optional<Instant> earliestMemberStart) {

    public FileCreationStage {
        require(id, "id", DEFAULT);
        require(earliestMemberStart, "earliest member start", DEFAULT);
    }
}
