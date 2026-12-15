package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;

public sealed interface AdmissionDecision permits AdmissionDecision.Granted, AdmissionDecision.Denied {

    record Granted(CallReservation reservation) implements AdmissionDecision {

        public Granted {
            BuilderLifecycle.require(reservation, "reservation", DEFAULT);
        }
    }

    record Denied() implements AdmissionDecision {}
}
