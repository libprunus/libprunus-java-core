package org.libprunus.ai.client

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.observation.*
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.SearchObservation
import org.libprunus.ai.outcome.fixture.OutcomeFacts
import spock.lang.AutoCleanup
import spock.lang.Specification

class ObserverIsolationIntegrationSpec extends Specification {
    @AutoCleanup StandaloneCalls host = new StandaloneCalls(Delivery.STREAM)

    def 'a stalled preview leaves search delivery and the original streaming answer independent'() {
        given:
        def client = host.client()
        def call = client.prepare(host.request()).call()
        def release = new CountDownLatch(1)
        def previewText = new CompletableFuture<String>()
        def search = new CompletableFuture<SearchObservation>()
        def scan = new PreviewScan() {
            PreviewScanResult check(String suffix, PreviewScanBoundary boundary) {
                new PreviewScanResult.Release(suffix.length())
            }
            void close() {}
        }
        def preview = PreviewOptions.builder({ observation ->
            if (observation instanceof PreviewObservation.Released) {
                previewText.complete(observation.text())
                assert release.await(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS) : 'Preview was never released'
            }
        } as PreviewObserver).scanner({ scan } as PreviewScanner).build()
        def options = SendOptions.builder().window(host.time.original()).preview(preview)
            .searchObserver({ search.complete(it) } as SearchObserver).build()

        when:
        def result = client.send(call, options)

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            previewText.get(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS) == 'kite'
            search.get(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS) == OutcomeFacts.searchObservation()
            host.peer.requests()*.body() == [call.request().body()]
        }

        cleanup:
        release?.countDown()
    }
}
