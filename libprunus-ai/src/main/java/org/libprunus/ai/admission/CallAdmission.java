package org.libprunus.ai.admission;

import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.CancellationSignal;

public interface CallAdmission {

    AdmissionDecision acquire(AdmissionRequest request, CallWindow window, CancellationSignal cancellation);
}
