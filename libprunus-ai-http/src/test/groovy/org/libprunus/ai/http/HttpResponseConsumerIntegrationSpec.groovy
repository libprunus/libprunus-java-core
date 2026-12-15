package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.contentHead
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.ResponseProgress.snapshot
import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import org.libprunus.ai.admission.LargeResponsePermit
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.ResponsePermitGate
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class HttpResponseConsumerIntegrationSpec extends Specification {
    private static final int FRAMING_FIELDS = response(200).split('\r\n\r\n')[0].split('\r\n').size() - 1
    private static final int HEADER_COUNT = 3

    def "a response with #custom custom header fields is #outcome at the header count limit and publishes no partial head"() {
        given:
        def data = new HttpTransportTestData()
        def limit = ReceptionLimits.builder().headerCount(HEADER_COUNT).build()
        def sender = data.open(profiles: [limit])
        def fields = (1..custom).collect { "X-Field-${it}: value\r\n" }.join()
        data.peer.reply(response(200, fields))

        when:
        def result = data.send(sender, data.original(), reception: limit)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            (result instanceof TransportExchange.Received) == accepted
            result.evidence().problems().contains(ObservationProblem.RECEIVE_LIMIT) == !accepted
            data.heads.size() == (accepted ? 1 : 0)
            data.records.size() == (accepted ? 1 : 0)
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        custom                            || accepted
        HEADER_COUNT - FRAMING_FIELDS     || true
        HEADER_COUNT - FRAMING_FIELDS + 1 || false
        HEADER_COUNT * 20                 || false

        outcome = accepted ? 'accepted' : 'refused'
    }

    def "a permit granted before any body byte resumes the response with nothing staged and delivers the exact body"() {
        given:
        def data = new HttpTransportTestData()
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> 1L }
        def permit = Mock(LargeResponsePermit)
        def gate = new ResponsePermitGate()
        def sender = data.open(permits: permits)
        def original = data.original()
        def sendBody = new CountDownLatch(1)
        data.peer.reply { OutputStream output ->
            write(output, contentHead(2))
            await(sendBody, 'sendBody')
            write(output, '{}')
        }
        def ticket = sender.tryReserve(original).orElseThrow()

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        def completion = exchange.completion().toCompletableFuture()
        await(gate.entered, 'response permit wait before any body byte')
        gate.grant(permit)
        awaitLeftAwaitingPermit(exchange)
        def stagedBeforeBody = snapshot(exchange)
        sendBody.countDown()
        def result = await(completion)
        closeWithinBudget(exchange)
        data.closeAndDrain(sender)

        then:
        1 * permits.acquire(_, _) >> { window, signal -> gate.acquire(window, signal) }
        1 * permit.close()
        verifyAll {
            stagedBeforeBody.staged == 0
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            result.wireBytesAdmitted() == 2L
            result.recordsAdmitted() == 1
            data.records.collect { new String(it.data().toArray(), UTF_8) } == ['{}']
            data.capacityReturnedOnce()
        }

        cleanup:
        sendBody?.countDown()
        gate?.cancel()
        data?.close()
    }

    private static void awaitLeftAwaitingPermit(exchange) {
        long giveUp = System.nanoTime() + BUDGET.toNanos()
        while (withinBudget('consumer body state', {
            synchronized (exchange) { exchange.consumer.bodyState == HttpResponseConsumer.BodyState.AWAITING_PERMIT }
        } as Callable<Boolean>)) {
            if (System.nanoTime() > giveUp) {
                throw new AssertionError('Wait budget exhausted for the consumer to leave AWAITING_PERMIT')
            }
            Thread.onSpinWait()
        }
    }
}
