package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.await

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.function.LongSupplier
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class ExchangeSenderNoResendIntegrationSpec extends Specification {
    private enum Failure { TIMEOUT, LOST_CONNECTION }

    private static final Duration WINDOW = Duration.ofSeconds(5)

    def "after a #failure the request is not sent again although the peer would answer a second attempt"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original(window: ControlledWindow.starting(WINDOW, data.time::nanoTime as LongSupplier))
        def ticket = sender.tryReserve(original).orElseThrow()
        def requestSeen = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        switch (failure) {
            case Failure.TIMEOUT -> data.peer.reply { OutputStream ignored ->
                requestSeen.countDown()
                await(release, 'peer release after the local timeout')
                false
            }
            case Failure.LOST_CONNECTION -> data.peer.dropResponse()
        }
        data.peer.reply(response(200))

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        def completion = exchange.completion().toCompletableFuture()
        if (failure == Failure.TIMEOUT) {
            await(requestSeen, 'request reaching the peer')
            data.time.advance(WINDOW)
        }
        def result = await(completion)
        release.countDown()
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.executeEntered()
            data.peer.requests*.start() == ["GET ${original.request().path()} HTTP/1.1".toString()]
            data.heads.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        release?.countDown()
        data?.close()

        where:
        failure << Failure.values().toList()
    }
}
