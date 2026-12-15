package org.libprunus.ai.admission.fixture

import java.util.concurrent.Callable
import org.libprunus.ai.credential.fixture.FixtureWorkers

final class AdmissionRace {
    private AdmissionRace() {
    }

    static List<Object> run(List<? extends Callable<?>> actions) {
        FixtureWorkers.race(actions)
    }
}
