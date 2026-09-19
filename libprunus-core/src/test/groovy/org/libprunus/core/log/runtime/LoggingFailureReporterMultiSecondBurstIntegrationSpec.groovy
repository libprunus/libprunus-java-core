package org.libprunus.core.log.runtime

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import spock.lang.Specification

class LoggingFailureReporterMultiSecondBurstIntegrationSpec extends Specification {

    def "detailed output cap renews when wall-clock crosses a second boundary under concurrent load"() {
        given: "a fresh reporter and captured stderr"
        def reporter = new LoggingFailureReporter()
        def originalErr = System.err
        def captured = new ByteArrayOutputStream()
        System.setErr(new PrintStream(captured, true))

        and: "two consecutive bursts of concurrent offers, each tagged with its burst label"
        int threads = 8
        int perBurst = 30
        int maxDetailedPerSecond = LoggingFailureReporter.MAX_DETAILED_PER_SECOND
        def pool = Executors.newFixedThreadPool(threads)
        def workerFailures = Collections.synchronizedList([])
        def runBurst = { String tag ->
            def start = new CountDownLatch(1)
            def done = new CountDownLatch(threads)
            threads.times { t ->
                pool.submit {
                    try {
                        start.await(2, TimeUnit.SECONDS)
                        perBurst.times { i -> reporter.offer("${tag}.${t}.${i}", new RuntimeException("e")) }
                    } catch (Throwable workerError) {
                        workerFailures << workerError
                    } finally {
                        done.countDown()
                    }
                }
            }
            long beginSecond = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - reporter.@startNanos)
            start.countDown()
            assert done.await(5, TimeUnit.SECONDS)
            long endSecond = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - reporter.@startNanos)
            (endSecond - beginSecond) + 1
        }

        when: "the first burst runs, the wall-clock advances past one second, then the second burst runs"
        long firstBuckets = runBurst("first")
        Thread.sleep(1_100L)
        long secondBuckets = runBurst("second")

        then: "the captured stderr contains detailed lines tagged with both burst labels — proving each burst contributed admitted offers"
        workerFailures.isEmpty()
        def output = captured.toString()
        def firstDetailed = output.findAll(/first\.\d+\.\d+/).size()
        def secondDetailed = output.findAll(/second\.\d+\.\d+/).size()

        firstDetailed >= 1
        firstDetailed <= maxDetailedPerSecond * firstBuckets

        and: "the second burst's detailed count stays within the buckets its own wall-clock span renewed — a concurrent burst may straddle any number of second boundaries under load"
        secondDetailed >= 1
        secondDetailed <= maxDetailedPerSecond * secondBuckets

        and: "every offered event was tracked: detailed lines plus dropped counter equals the total offers"
        (reporter.@droppedCount.sum() + firstDetailed + secondDetailed) == (2L * threads * perBurst)

        cleanup:
        pool?.shutdownNow()
        System.setErr(originalErr)
    }
}
