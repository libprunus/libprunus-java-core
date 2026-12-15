package org.libprunus.core.log.runtime

import static org.libprunus.core.log.runtime.fixture.LoggingFailureReporterWaitBudget.WAIT_BUDGET_NANOS

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import spock.lang.Specification

class LoggingFailureReporterMultiSecondBurstPerformanceSpec extends Specification {

    def "detailed output cap renews at a reporter bucket boundary under concurrent load"() {
        given: "a fresh reporter and captured stderr"
        def reporter = new LoggingFailureReporter()
        def originalErr = System.err
        def captured = new ByteArrayOutputStream()
        System.setErr(new PrintStream(captured, true))

        and: "two consecutive bursts of concurrent offers, each tagged with its burst label"
        int threads = 8
        int perBurst = 30
        int maxDetailedPerSecond = LoggingFailureReporter.MAX_DETAILED_PER_SECOND
        def pool = Executors.newScheduledThreadPool(threads)
        long reporterStartNanos = reporter.@startNanos
        def workerFailures = Collections.synchronizedList([])
        def runBurst = { String tag ->
            def start = new CountDownLatch(1)
            def done = new CountDownLatch(threads)
            threads.times { t ->
                pool.submit {
                    try {
                        assert start.await(WAIT_BUDGET_NANOS, TimeUnit.NANOSECONDS):
                                "Timed out waiting for the ${tag} burst to start"
                        perBurst.times { i -> reporter.offer("${tag}.${t}.${i}", new RuntimeException("e")) }
                    } catch (Throwable workerError) {
                        workerFailures << workerError
                    } finally {
                        done.countDown()
                    }
                }
            }
            long beginSecond = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - reporterStartNanos)
            start.countDown()
            assert done.await(WAIT_BUDGET_NANOS, TimeUnit.NANOSECONDS):
                    "Timed out waiting for the ${tag} burst to complete"
            long endSecond = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - reporterStartNanos)
            [(endSecond - beginSecond) + 1, endSecond]
        }

        when: "the first burst runs, the next reporter bucket starts, then the second burst runs"
        def (firstBuckets, firstEndSecond) = runBurst("first")
        awaitBucketBoundary(pool, reporterStartNanos, firstEndSecond + 1L)
        def (secondBuckets) = runBurst("second")

        then: "the captured stderr contains detailed lines tagged with both burst labels - proving each burst contributed admitted offers"
        workerFailures.isEmpty()
        def output = captured.toString()
        def firstDetailed = output.findAll(/first\.\d+\.\d+/).size()
        def secondDetailed = output.findAll(/second\.\d+\.\d+/).size()

        firstDetailed >= 1
        firstDetailed <= maxDetailedPerSecond * firstBuckets

        and: "the second burst's detailed count stays within the buckets its own wall-clock span renewed - a concurrent burst may straddle any number of second boundaries under load"
        secondDetailed >= 1
        secondDetailed <= maxDetailedPerSecond * secondBuckets

        and: "every offered event was tracked: detailed lines plus dropped counter equals the total offers"
        (reporter.@droppedCount.sum() + firstDetailed + secondDetailed) == (2L * threads * perBurst)

        cleanup:
        pool?.shutdownNow()
        System.setErr(originalErr)
    }

    private static void awaitBucketBoundary(ScheduledExecutorService pool, long reporterStartNanos, long nextSecond) {
        long boundaryNanos = reporterStartNanos + TimeUnit.SECONDS.toNanos(nextSecond)
        long waitStarted = System.nanoTime()
        if (waitStarted - boundaryNanos < 0L) {
            def boundaryReached = new CountDownLatch(1)
            pool.schedule({ boundaryReached.countDown() } as Runnable, boundaryNanos - waitStarted, TimeUnit.NANOSECONDS)
            long remaining = WAIT_BUDGET_NANOS - (System.nanoTime() - waitStarted)
            assert remaining > 0L && boundaryReached.await(remaining, TimeUnit.NANOSECONDS):
                    "Timed out waiting for reporter bucket ${nextSecond} to start"
        }
        long observed = System.nanoTime()
        assert observed - waitStarted < WAIT_BUDGET_NANOS:
                "Timed out waiting for reporter bucket ${nextSecond} to start"
        assert observed - boundaryNanos >= 0L: "Reporter bucket ${nextSecond} has not started"
    }
}
