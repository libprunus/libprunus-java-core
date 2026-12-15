package org.libprunus.core.log.runtime

import static org.libprunus.core.log.runtime.fixture.LoggingFailureReporterWaitBudget.WAIT_BUDGET_NANOS

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import spock.lang.Specification

class LoggingFailureReporterConcurrentBurstPerformanceSpec extends Specification {

    def "concurrent burst keeps detailed output capped and records dropped events"() {
        given: "a fresh reporter instance and captured stderr"
        def reporter = new LoggingFailureReporter()
        def originalErr = System.err
        def captured = new ByteArrayOutputStream()
        System.setErr(new PrintStream(captured, true))

        and: "a concurrent burst setup"
        int threads = 16
        int perThread = 20
        int maxDetailedPerSecond = LoggingFailureReporter.MAX_DETAILED_PER_SECOND
        def start = new CountDownLatch(1)
        def done = new CountDownLatch(threads)
        def workerFailures = Collections.synchronizedList([])
        def pool = Executors.newFixedThreadPool(threads)

        when:
        (1..threads).each { t ->
            pool.submit {
                try {
                    assert start.await(WAIT_BUDGET_NANOS, TimeUnit.NANOSECONDS):
                            "Timed out waiting for the concurrent burst to start for worker ${t}"
                    (1..perThread).each { i ->
                        reporter.offer("thread-${t}.event-${i}", new RuntimeException("err-${t}-${i}"))
                    }
                } catch (Throwable workerError) {
                    workerFailures << workerError
                } finally {
                    done.countDown()
                }
            }
        }
        long beginSecond = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - reporter.@startNanos)
        start.countDown()
        assert done.await(WAIT_BUDGET_NANOS, TimeUnit.NANOSECONDS):
                "Timed out waiting for all concurrent burst workers to finish"
        long endSecond = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - reporter.@startNanos)

        then:
        workerFailures.isEmpty()
        def output = captured.toString()
        def detailedCount = output.count("libprunus logging failure at")
        def droppedSum = reporter.@droppedCount.sum()
        int admittable = maxDetailedPerSecond * ((endSecond - beginSecond) + 1)
        detailedCount >= 1
        detailedCount <= admittable
        detailedCount + droppedSum == threads * perThread

        cleanup:
        pool?.shutdownNow()
        System.setErr(originalErr)
    }
}
