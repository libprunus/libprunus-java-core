package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.protocol.ConnectionAuthorization.Decision.ALLOW

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.clock.CancellationRegistration
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class HttpWriterFenceIntegrationSpec extends Specification {

    def "force-close fences a governed writer before its exchange cleanup starts"() {
        given:
        def data = new HttpTransportTestData()
        def alternate = new DestinationBinding(new EndpointId('fenced-alternate'), data.destination.receiver(), data.destination.account())
        def destinations = [data.destination, alternate]
        def endpoints = [data.endpoint([:]), data.endpoint(registration:
            data.registration(destination: alternate, connectTimeout: BUDGET.dividedBy(2)))]
        def capacity = SendCapacityPool.create(destinations.size())
        def sender = data.open(endpoints: endpoints, capacity: capacity)
        def entered = destinations.collect { new CountDownLatch(1) }
        def decisions = destinations.collect { new CountDownLatch(1) }
        def closingExchange = new CompletableFuture<Integer>()
        def releaseClose = new CountDownLatch(1)
        def closeTask = new FutureTask<Void>({ sender.close() } as Runnable, null)
        def closingThread = Thread.ofVirtual().unstarted(closeTask)
        def originals = destinations.withIndex().collect { destination, index ->
            data.original(destination: destination, cancellation: holdFirstActiveClose(index, closingExchange, releaseClose))
        }
        def submissions = originals.withIndex().collect { original, index ->
            data.submission(sender.tryReserve(original).orElseThrow(), authorization: { ignored ->
                entered[index].countDown()
                await(decisions[index], 'authority decision after force-close onset')
                ALLOW
            }).build()
        }
        data.peer.reply(response(200))

        when:
        def exchanges = submissions.collect { sender.submit(it) }
        entered.each { await(it, 'governed writer awaiting authority') }
        closingThread.start()
        int firstClosing = await(closingExchange, 'force-close to enter the first active exchange')
        int governed = 1 - firstClosing
        def governedCompletion = exchanges[governed].completion().toCompletableFuture()
        boolean awaitingBeforeDecision = !governedCompletion.isDone()
        decisions[governed].countDown()
        def result = await(governedCompletion, 'governed writer to observe the sender fence')
        boolean closeStillInProgress = !closeTask.isDone()
        decisions[firstClosing].countDown()
        releaseClose.countDown()
        await(closeTask, 'force-close to finish')
        data.peer.drain()

        then:
        verifyAll {
            awaitingBeforeDecision
            closeStillInProgress
            result instanceof TransportExchange.Uncertain
            result.exchange() == originals[governed].exchange()
            result.executeEntered()
            result.handoff() instanceof HandoffEvidence.Unproven
            data.peer.bytesSeen.get() == 0
            data.peer.requests.isEmpty()
            sender.isTerminated()
        }

        cleanup:
        decisions?.each { it.countDown() }
        releaseClose?.countDown()
        try {
            if (closingThread != null && closingThread.state != Thread.State.NEW) {
                await(closeTask, 'force-close cleanup')
            }
        } finally {
            data?.close()
        }
    }

    def "an approved governed write #ordering"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def entered = new CountDownLatch(1)
        def allow = new CountDownLatch(1)
        def written = new CountDownLatch(1)
        def respond = new CountDownLatch(1)
        def original = data.original()
        def submission = data.submission(sender.tryReserve(original).orElseThrow(), authorization: { ignored ->
            entered.countDown()
            await(allow, 'authority approval before write')
            ALLOW
        }).build()
        data.peer.reply { OutputStream output ->
            written.countDown()
            if (draining) {
                write(output, response(200))
            } else {
                await(respond, 'force-close after observing original bytes')
            }
        }

        when:
        def exchange = sender.submit(submission)
        await(entered, 'governed authority decision')
        if (draining) {
            sender.shutdown()
        }
        allow.countDown()
        await(written, 'peer to read the approved original request')
        if (!draining) {
            closeWithinBudget(sender)
        }
        respond.countDown()
        def result = await(exchange.completion().toCompletableFuture())
        data.closeAndDrain(sender)

        then:
        verifyAll {
            (result instanceof TransportExchange.Received) == draining
            (result instanceof TransportExchange.Uncertain) == !draining
            result.exchange() == original.exchange()
            result.executeEntered()
            data.peer.requests*.start() == ['GET /exchange-1 HTTP/1.1']
            data.peer.bytesSeen.get() > 0
            data.capacityReturnedOnce()
        }

        cleanup:
        allow?.countDown()
        respond?.countDown()
        data?.close()

        where:
        ordering                              || draining
        'wins before the force-close fence'   || false
        'continues during ordinary draining'  || true
    }

    private static CancellationSignal holdFirstActiveClose(int index, CompletableFuture<Integer> closing,
                                                           CountDownLatch release) {
        def registrations = new AtomicInteger()
        [
            cancelled: { false },
            onCancel: { Runnable ignored ->
                boolean active = registrations.incrementAndGet() == 2
                return { ->
                    if (active && closing.complete(index)) {
                        await(release, 'first active exchange cleanup to finish')
                    }
                } as CancellationRegistration
            }
        ] as CancellationSignal
    }
}
