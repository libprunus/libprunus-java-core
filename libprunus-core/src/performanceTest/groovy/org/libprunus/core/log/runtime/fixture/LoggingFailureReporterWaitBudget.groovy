package org.libprunus.core.log.runtime.fixture

import java.util.concurrent.TimeUnit

final class LoggingFailureReporterWaitBudget {

    static final long WAIT_BUDGET_NANOS = TimeUnit.SECONDS.toNanos(5)

    private LoggingFailureReporterWaitBudget() {}
}
