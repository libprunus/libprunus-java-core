package org.libprunus.core.log.runtime

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import spock.lang.Specification

class LoggingFailureReporterConcurrentBurstIntegrationSpec extends Specification {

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
        def pool = Executors.newFixedThreadPool(threads)

        when:
        (1..threads).each { t ->
            pool.submit {
                start.await(2, TimeUnit.SECONDS)
                (1..perThread).each { i ->
                    reporter.offer("thread-${t}.event-${i}", new RuntimeException("err-${t}-${i}"))
                }
                done.countDown()
            }
        }
        long beginSecond = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - reporter.@startNanos)
        start.countDown()
        boolean allWorkersFinished = done.await(5, TimeUnit.SECONDS)
        long endSecond = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - reporter.@startNanos)

        then:
        allWorkersFinished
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
