package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.CHUNKED_RESPONSE_HEAD
import static org.libprunus.ai.http.fixture.HttpPeer.chunk
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.ResponseProgress.snapshot
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.outcome.ObservationProblem.BODY_IDLE
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSONL

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.function.LongSupplier
import org.libprunus.ai.admission.LargeResponsePermit
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.admission.PermitResult
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.ResponsePermitGate
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class HttpResponsePermitIdleIntegrationSpec extends Specification {

    def 'body idle cancels a pending permit and keeps the accepted prefix before releasing a racing grant'() {
        given:
        def data = new HttpTransportTestData()
        def idle = Duration.ofSeconds(1)
        def total = idle.multipliedBy(4)
        def window = ControlledWindow.starting(total, data.time::nanoTime as LongSupplier)
        def original = data.original(window: window, notAfter: data.time.instant().plus(total))
        def limits = ReceptionLimits.builder().bodyIdle(idle).build()
        def first = '{"ok":true}'
        def partial = '{"body":"leaf'
        def acceptedPrefix = first + '\n' + partial
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (long) partial.length() }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def released = new CountDownLatch(1)
        def finishPeer = new CountDownLatch(1)
        def sender = data.open(permits: permits, profiles: [limits])
        data.peer.reply { OutputStream output ->
            write(output, CHUNKED_RESPONSE_HEAD + chunk(acceptedPrefix + 'x'))
            await(finishPeer, 'peer ends after idle settlement')
        }
        def ticket = sender.tryReserve(original).orElseThrow()
        def submission = data.submission(ticket, reception: limits, format: JSONL).build()

        when:
        def exchange = sender.submit(submission)
        def completion = exchange.completion().toCompletableFuture()
        def attempt = await(gate.entered, 'permit acquisition before virtual time advances')
        def paused = snapshot(exchange)
        data.time.advance(idle.minusNanos(1))
        assert !completion.isDone()
        data.time.advance(Duration.ofNanos(1))
        def result = await(completion)
        await(released, 'racing permit release after idle settlement')
        finishPeer.countDown()
        data.peer.drain()

        then:
        1 * permits.acquire(_, _) >> { originalWindow, signal ->
            gate.acquire(originalWindow, signal, new PermitResult.Acquired(permit))
        }
        1 * permit.close() >> { released.countDown() }
        verifyAll {
            attempt.window().is(window)
            attempt.cancellation().is(original.cancellation())
            paused.staged == 1
            paused.decoded == acceptedPrefix.length()
            paused.retained == partial.length()
            paused.records == 1
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.notAfter() == original.notAfter()
            result.evidence().problems() == Set.of(BODY_IDLE)
            result.decodedBytesAdmitted() == acceptedPrefix.length()
            result.recordsAdmitted() == 1
            data.records.collect { new String(it.data().toArray(), UTF_8) } == [first]
            gate.interrupted.count == 0
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        gate?.cancel()
        finishPeer?.countDown()
        data?.close()
    }
}
