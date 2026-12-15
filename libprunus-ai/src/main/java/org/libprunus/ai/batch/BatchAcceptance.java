package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum;
import org.libprunus.ai.identity.RemoteBatchId;
import org.libprunus.ai.logging.RefusalRule;

public record BatchAcceptance(OriginalBatchStage creation, RemoteBatchId remote, Duration resultWindow) {

    boolean matches(AcceptanceTiming timing) {
        return resultWindow.equals(Duration.between(timing.acceptedAt(), timing.resultDeadline()));
    }

    public BatchAcceptance {
        require(creation, "original creation stage", DEFAULT);
        DEFAULT.requireCondition(
                creation.kind() == BatchStageKind.FILE_CREATION,
                "original creation stage",
                RefusalRule.BINDING,
                "Original creation stage must be file creation");
        require(remote, "remote batch id", DEFAULT);
        DurationBounds.requireDurationInNanos(
                resultWindow, "batch result window", DurationMinimum.POSITIVE, DurationDiagnostic.SUBJECT_DERIVED);
    }
}
