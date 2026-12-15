package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import org.libprunus.ai.http.fixture.HttpTransportTestData
import spock.lang.Specification

class HttpClientAssemblySpec extends Specification {

    private static final Duration SHORT_CLOSE_TIMEOUT = Duration.ofMillis(100)

    private static HttpTransportTestData dataWithCloseTimeout(Duration timeout) {
        new HttpTransportTestData(HttpTransportTestData.transportBounds().publicationCloseTimeout(timeout).build())
    }

    def "awaitWorkers returns while the clients are still running, the assembly is not terminated and permit waiters are still accepted until close"() {
        given:
        def data = dataWithCloseTimeout(SHORT_CLOSE_TIMEOUT)
        def assembly = HttpClientAssembly.open(data.configuration().build())
        boolean closed = false

        when:
        withinBudget('awaitWorkers against running clients', {
            assembly.awaitWorkers()
            null
        } as Callable<Void>)
        boolean terminatedWhileRunning = assembly.isTerminated()
        def acceptedWhileOpen = assembly.waitForResponsePermit {}
        await(acceptedWhileOpen, 'permit waiter accepted while open')
        assembly.close()
        closed = true
        def refusal = null
        try {
            assembly.waitForResponsePermit {}
        } catch (RejectedExecutionException failure) {
            refusal = failure
        }

        then:
        verifyAll {
            !terminatedWhileRunning
            acceptedWhileOpen.isDone()
            refusal instanceof RejectedExecutionException
        }

        cleanup:
        closeAssembly(assembly, data, closed)
    }

    def "an assembly is not terminated before close and is terminated once close has stopped its workers and scheduler"() {
        given:
        def data = dataWithCloseTimeout(BUDGET)
        def assembly = HttpClientAssembly.open(data.configuration().build())
        boolean closed = false
        boolean beforeClose = assembly.isTerminated()

        when:
        assembly.close()
        closed = true
        withinBudget('worker drain after close', {
            assembly.awaitWorkers()
            null
        } as Callable<Void>)
        boolean afterClose = assembly.isTerminated()

        then:
        verifyAll {
            !beforeClose
            afterClose
            data.time.isShutdown()
        }

        cleanup:
        closeAssembly(assembly, data, closed)
    }

    def "a response permit waiter that is still running holds termination back after close until it returns"() {
        given:
        def data = dataWithCloseTimeout(SHORT_CLOSE_TIMEOUT)
        def assembly = HttpClientAssembly.open(data.configuration().build())
        boolean closed = false
        def release = new CountDownLatch(1)
        def waiting = new CountDownLatch(1)
        def waiter = assembly.waitForResponsePermit {
            waiting.countDown()
            await(release, 'permit waiter release')
        }
        await(waiting, 'permit waiter start')

        when:
        assembly.close()
        closed = true
        withinBudget('worker drain with a busy permit waiter', {
            assembly.awaitWorkers()
            null
        } as Callable<Void>)
        boolean terminatedWhileWaiting = assembly.isTerminated()
        release.countDown()
        await(waiter, 'permit waiter completion')
        withinBudget('permit waiter pool to drain', {
            while (!assembly.isTerminated() && !Thread.currentThread().isInterrupted()) {
                Thread.yield()
            }
            null
        } as Callable<Void>)
        boolean terminatedAfterRelease = assembly.isTerminated()

        then:
        verifyAll {
            !terminatedWhileWaiting
            terminatedAfterRelease
        }

        cleanup:
        release?.countDown()
        closeAssembly(assembly, data, closed)
    }

    private static void closeAssembly(HttpClientAssembly assembly, HttpTransportTestData data, boolean closed) {
        try {
            if (assembly != null) {
                if (!closed) {
                    assembly.close()
                }
                assembly.awaitWorkers()
                assert assembly.isTerminated(): 'HTTP assembly workers did not terminate'
            }
        } finally {
            data?.close()
        }
    }
}
