package org.libprunus.core.bytes

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.core.bytes.fixture.BytesFixture
import spock.lang.Specification

class BytesIsolationIntegrationSpec extends Specification {

    static final int THREAD_COUNT = 8
    static final int CONTENT_SIZE = 256
    static final int AWAIT_SECONDS = 30

    def executor = Executors.newFixedThreadPool(THREAD_COUNT)

    def cleanup() {
        executor.shutdownNow()
        assert executor.awaitTermination(AWAIT_SECONDS, TimeUnit.SECONDS)
    }

    def "threads moving their own views over one shared Bytes each read the full remaining content from their own start position"() {
        given:
        def content = BytesFixture.patterned(CONTENT_SIZE)
        def shared = Bytes.copyOf(content)

        when:
        def results = readConcurrently(shared)

        then:
        results.size() == THREAD_COUNT
        results.indexed().every { threadIndex, result ->
            result.position == CONTENT_SIZE &&
                result.remaining == 0 &&
                result.collected == Arrays.copyOfRange(content, threadIndex, CONTENT_SIZE)
        }
    }

    def "the shared Bytes keeps its size, content and a fresh view at position zero after all threads moved their views"() {
        given:
        def content = BytesFixture.patterned(CONTENT_SIZE)
        def shared = Bytes.copyOf(content)

        when:
        def results = readConcurrently(shared)

        then:
        results.size() == THREAD_COUNT
        verifyAll {
            shared.size() == CONTENT_SIZE
            shared.toArray() == content
            shared.asReadOnlyBuffer().position() == 0
        }
    }

    private List<Map> readConcurrently(Bytes shared) {
        def ready = new CountDownLatch(THREAD_COUNT)
        def start = new CountDownLatch(1)
        def futures = (0..<THREAD_COUNT).collect { int threadIndex ->
            executor.submit(({
                def view = shared.asReadOnlyBuffer()
                view.position(threadIndex)
                ready.countDown()
                start.await()
                def collected = new byte[CONTENT_SIZE - threadIndex]
                view.get(collected)
                [position: view.position(), remaining: view.remaining(), collected: collected]
            } as Callable))
        }
        assert ready.await(AWAIT_SECONDS, TimeUnit.SECONDS)
        start.countDown()
        futures.collect { it.get(AWAIT_SECONDS, TimeUnit.SECONDS) }
    }
}
