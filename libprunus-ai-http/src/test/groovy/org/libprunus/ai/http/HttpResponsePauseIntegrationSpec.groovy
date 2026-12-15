package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.CHUNKED_RESPONSE_HEAD
import static org.libprunus.ai.http.fixture.HttpPeer.chunk
import static org.libprunus.ai.http.fixture.HttpPeer.contentHead
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.ResponseProgress.snapshot
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSONL
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.function.LongSupplier
import org.libprunus.ai.admission.LargeResponsePermit
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.admission.PermitResult
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.http.fixture.HttpPeer
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.IdlePoolObserver
import org.libprunus.ai.http.fixture.PeerReadEvents
import org.libprunus.ai.http.fixture.ResponsePermitGate
import org.libprunus.ai.http.fixture.TransportCancellation
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.wire.ReceiveBoundary
import spock.lang.Specification

class HttpResponsePauseIntegrationSpec extends Specification {

    def "a paused response retains only the original credit and resumes at the exact byte"() {
        given:
        def data = new HttpTransportTestData(HttpTransportTestData.transportBounds().build(), HttpPeer.deferredAccept())
        def readEvents = new PeerReadEvents(data.peer)
        int credit = HttpResponseConsumer.RECEIVE_CREDIT
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (long) credit }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def sender = data.open(permits: permits)
        def cancellation = new TransportCancellation()
        def original = data.original(cancellation: cancellation)
        def remainingAtReservation = original.window().remaining().total()
        def elapsedBeforeSubmit = Duration.ofNanos(1)
        def sendPrefix = new CountDownLatch(1)
        def sendTail = new CountDownLatch(1)
        def tailWritten = new CountDownLatch(1)
        def prefix = '{"body":"'.padRight(credit, '0123456789')
        def tail = 'tail"}'
        int length = credit + tail.length()
        data.peer.reply { OutputStream output ->
            write(output, contentHead(length))
            await(sendPrefix, 'sendPrefix')
            write(output, prefix)
            await(sendTail, 'sendTail')
            try {
                write(output, tail)
            } finally {
                tailWritten.countDown()
            }
        }
        def submission = data.submission(sender.tryReserve(original).orElseThrow(), sink: readEvents.observe(sender, data.sink())).build()

        when:
        data.time.advance(elapsedBeforeSubmit)
        def exchange = sender.submit(submission)
        def completion = exchange.completion().toCompletableFuture()
        releaseOnCompletion(completion, readEvents.readDisabled, tailWritten)
        data.peer.startAccepting()
        def attempt = await(gate.entered, 'permit acquisition before body bytes')
        def heldAtHead = snapshot(exchange)
        sendPrefix.countDown()
        await(readEvents.readDisabled, 'readEvents.readDisabled')
        sendTail.countDown()
        await(tailWritten, 'tailWritten')
        def paused = snapshot(exchange)
        boolean readStillDisabled = !readEvents.hasReadInterest() && readEvents.readEnabled.count == 1
        boolean sinkStillEmpty = data.records.isEmpty()
        boolean stillWaiting = !completion.isDone()
        gate.grant(permit)
        def result = await(completion)
        closeWithinBudget(exchange)

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        1 * permit.close()
        boolean exactBodyDelivered = data.records.size() == 1 &&
            new String(data.records.first().data().toArray(), UTF_8) == prefix + tail
        verifyAll {
            heldAtHead == [staged: 0, wire: 0L, decoded: 0L, records: 0, retained: 0L]
            readEvents.responseThread != null
            !attempt.thread().is(readEvents.responseThread)
            attempt.window().is(original.window())
            attempt.cancellation().is(cancellation)
            attempt.remaining() == remainingAtReservation.minus(elapsedBeforeSubmit)
            paused == [staged: credit, wire: 0L, decoded: 0L, records: 0, retained: 0L]
            readStillDisabled
            sinkStillEmpty
            stillWaiting
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            result.wireBytesAdmitted() == length
            result.decodedBytesAdmitted() == length
            result.recordsAdmitted() == 1
            result.receiveStop() == Optional.of(TransportExchange.ReceiveStop.VERIFIED_EOF)
            exactBodyDelivered
            data.capacityReturnedOnce()
        }

        cleanup:
        gate?.cancel()
        sendPrefix?.countDown()
        sendTail?.countDown()
        try {
            readEvents?.close()
        } finally {
            data?.close()
        }
    }

    def "body bytes that arrive with the response head and EOF reach the sink only after the response permit is granted"() {
        given:
        def data = new HttpTransportTestData()
        def readEvents = new PeerReadEvents(data.peer)
        def pool = new IdlePoolObserver(data.peer.origin())
        def payload = '{"first":true}'
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (payload.length() - 1L) }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def sender = data.open(permits: permits)
        def original = data.original()
        data.peer.reply { OutputStream output -> write(output, contentHead(payload.length(), true) + payload) }
        def submission = data.submission(sender.tryReserve(original).orElseThrow(), sink: readEvents.observe(sender, data.sink())).build()

        when:
        def exchange = sender.submit(submission)
        def completion = exchange.completion().toCompletableFuture()
        releaseOnCompletion(completion, readEvents.readEnabled)
        await(readEvents.readEnabled, 'readEvents.readEnabled')
        pool.awaitIdle()
        def paused = snapshot(exchange)
        boolean sinkStillEmpty = data.records.isEmpty()
        boolean stillWaiting = !completion.isDone()
        gate.grant(permit)
        def result = await(completion)

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        1 * permit.close()
        verifyAll {
            paused == [staged: payload.length(), wire: 0L, decoded: 0L, records: 0, retained: 0L]
            sinkStillEmpty
            stillWaiting
            data.heads*.status() == [200]
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            result.wireBytesAdmitted() == payload.length()
            result.receiveStop() == Optional.of(TransportExchange.ReceiveStop.VERIFIED_EOF)
            data.records.collect { new String(it.data().toArray(), UTF_8) } == [payload]
        }

        cleanup:
        gate?.cancel()
        try {
            try {
                pool?.close()
            } finally {
                readEvents?.close()
            }
        } finally {
            data?.close()
        }
    }

    def "an unknown-length body pauses when offered decoded bytes would cross the threshold"() {
        given:
        def data = new HttpTransportTestData()
        def firstDelivered = new CountDownLatch(1)
        def delivered = new CopyOnWriteArrayList<String>()
        def first = '1\n'
        def second = '222\n'
        int threshold = first.length()
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (long) threshold }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def sender = data.open(permits: permits)
        def original = data.original()
        def sink = [
            head: { TransportExchange.ResponseHead head -> data.heads.add(head); ACCEPT },
            record: { ReceiveBoundary.ReceivedRecord record ->
                delivered.add(new String(record.data().toArray(), UTF_8))
                firstDelivered.countDown()
                ACCEPT
            }
        ] as TransportExchange.ResponseSink
        data.peer.reply { OutputStream output ->
            write(output, CHUNKED_RESPONSE_HEAD + chunk(first))
            await(firstDelivered, 'firstDelivered')
            write(output, chunk(second) + '0\r\n\r\n')
        }
        def submission = data.submission(sender.tryReserve(original).orElseThrow(), format: JSONL, sink: sink).build()

        when:
        def exchange = sender.submit(submission)
        def completion = exchange.completion().toCompletableFuture()
        releaseOnCompletion(completion, firstDelivered)
        await(gate.entered, 'permit acquisition on the oversized unknown-length offer')
        def paused = snapshot(exchange)
        def deliveredBeforeResume = List.copyOf(delivered)
        gate.grant(permit)
        def result = await(completion)

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        1 * permit.close()
        verifyAll {
            data.heads.size() == 1
            def headers = data.heads.first().headers()
            headers.findAll { it.name().equalsIgnoreCase('Transfer-Encoding') }*.value() == ['chunked']
            headers.every { !it.name().equalsIgnoreCase('Content-Length') }
            def admittedFromSecond = paused.decoded - first.length()
            admittedFromSecond >= 0 && admittedFromSecond < second.length()
            paused.staged > 0
            admittedFromSecond + paused.staged == second.length()
            paused.records == 1
            deliveredBeforeResume == ['1']
            delivered == ['1', '222']
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            result.decodedBytesAdmitted() == first.length() + second.length()
            result.recordsAdmitted() == 2
        }

        cleanup:
        gate?.cancel()
        firstDelivered?.countDown()
        data?.close()
    }

    def "#termination releases the paused wait, buffer, socket and capacity #whenTerminated"() {
        given:
        def data = new HttpTransportTestData()
        def readEvents = new PeerReadEvents(data.peer)
        int credit = HttpResponseConsumer.RECEIVE_CREDIT
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> (long) credit }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def released = new CountDownLatch(1)
        def sender = data.open(permits: permits)
        def total = Duration.ofSeconds(3)
        def deadline = data.time.instant().plus(total)
        def window = ControlledWindow.starting(total, data.time::nanoTime as LongSupplier)
        def cancellation = new TransportCancellation()
        def original = data.original(window: window, notAfter: deadline, cancellation: cancellation)
        def partialBody = '{}'.padRight(credit)
        data.peer.reply { OutputStream output -> write(output, contentHead(credit + 1) + partialBody) }
        def submission = data.submission(sender.tryReserve(original).orElseThrow(), sink: readEvents.observe(sender, data.sink())).build()

        when:
        def exchange = sender.submit(submission)
        def completion = exchange.completion().toCompletableFuture()
        releaseOnCompletion(completion, readEvents.readDisabled)
        await(readEvents.readDisabled, 'paused response reads to stop')
        def attempt = await(gate.entered, 'paused response permit wait to start')
        def staged = snapshot(exchange)
        data.time.advance(total.minusNanos(1))
        boolean activeJustBeforeDeadline = !completion.isDone() && gate.interrupted.count == 1 && !gate.decision.isDone()
        if (cancelledBySignal) {
            withinBudget('original cancellation while paused', {
                cancellation.cancel()
                null
            } as Callable<Void>)
        } else if (closedByCaller) {
            data.time.advanceMonotonic(Duration.ofNanos(1))
            data.time.setUtc(deadline)
            closeWithinBudget(exchange)
        } else {
            data.time.advance(Duration.ofNanos(1))
        }
        def result = await(completion)
        data.peer.drain()
        await(released, 'late response permit release')
        boolean capacityReturnedBeforeTeardown = data.capacityReturnedOnce()
        closeWithinBudget(exchange)
        data.time.advance(Duration.ZERO)
        closeWithinBudget(sender)
        def releasedState = snapshot(exchange)

        then:
        1 * permits.acquire(_, _) >> { originalWindow, signal ->
            gate.acquire(originalWindow, signal, new PermitResult.Acquired(permit))
        }
        1 * permit.close() >> { released.countDown() }
        verifyAll {
            staged == [staged: credit, wire: 0L, decoded: 0L, records: 0, retained: 0L]
            activeJustBeforeDeadline
            attempt.cancellation().is(original.cancellation())
            cancellation.cancelled() == cancelledBySignal
            data.time.instant() == (cancelledBySignal ? deadline.minusNanos(1) : deadline)
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.notAfter() == Optional.of(deadline)
            result.executeEntered()
            result.wireBytesAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            gate.interrupted.count == 0
            readEvents.readEnabled.count == 1
            releasedState.staged == 0
            data.records.isEmpty()
            data.peer.requests.size() == 1
            capacityReturnedBeforeTeardown
            data.capacityReturnedOnce()
            sender.isTerminated()
        }

        cleanup:
        gate?.cancel()
        try {
            readEvents?.close()
        } finally {
            data?.close()
        }

        where:
        termination                    | whenTerminated                 || closedByCaller | cancelledBySignal
        'Caller cancellation'          | 'at the original deadline'     || true           | false
        'Original total-window expiry' | 'at the original deadline'     || false          | false
        'Original cancellation signal' | 'before the original deadline' || false          | true
    }

    private static void releaseOnCompletion(CompletableFuture<?> completion, CountDownLatch... signals) {
        completion.whenComplete { ignored, failure -> signals.each { it.countDown() } }
    }

}
