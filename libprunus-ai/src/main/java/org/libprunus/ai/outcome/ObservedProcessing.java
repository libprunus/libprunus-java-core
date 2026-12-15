package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.ProcessingId;

public sealed interface ObservedProcessing
        permits ObservedProcessing.Verified, ObservedProcessing.Mismatch, ObservedProcessing.Unverified {

    record Verified(ProcessingId actual, ProcessingEvidenceBasis basis) implements ObservedProcessing {
        public Verified {
            BuilderLifecycle.require(actual, "observed processing identity", OUTCOME);
            BuilderLifecycle.require(basis, "processing evidence basis", OUTCOME);
        }
    }

    record Mismatch(ProcessingEvidenceBasis basis) implements ObservedProcessing {
        public Mismatch {
            BuilderLifecycle.require(basis, "processing evidence basis", OUTCOME);
        }
    }

    record Unverified() implements ObservedProcessing {}
}
