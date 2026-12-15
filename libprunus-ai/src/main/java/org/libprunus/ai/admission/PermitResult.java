package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;

public sealed interface PermitResult permits PermitResult.Acquired, PermitResult.WindowClosed, PermitResult.Cancelled {

    record Acquired(LargeResponsePermit permit) implements PermitResult {

        public Acquired {
            BuilderLifecycle.require(permit, "large response permit", DEFAULT);
        }
    }

    record WindowClosed() implements PermitResult {}

    record Cancelled() implements PermitResult {}
}
