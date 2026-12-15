package org.libprunus.core.log.runtime.fixture

import java.time.Duration

final class BindingProbeWaitBudget {

    static final Duration PROBE_WAIT = Duration.ofSeconds(15)

    private BindingProbeWaitBudget() {}
}
