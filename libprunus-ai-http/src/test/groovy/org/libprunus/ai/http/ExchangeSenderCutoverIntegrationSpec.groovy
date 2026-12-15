package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget

import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import org.apache.hc.core5.io.CloseMode
import org.apache.hc.core5.reactor.IOReactorStatus
import org.apache.hc.core5.util.TimeValue
import org.libprunus.ai.http.fixture.HttpPeer
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class ExchangeSenderCutoverIntegrationSpec extends Specification {

    def "cutover waits for both policy clients to terminate while a submitted exchange drains"() {
        given:
        def data = new HttpTransportTestData(HttpTransportTestData.transportBounds().build(), HttpPeer.deferredAccept())
        def otherDestination = new DestinationBinding(
            new EndpointId('draining-endpoint'), data.destination.receiver(), data.destination.account())
        def sender = data.open(endpoints: [
            data.endpoint(registration: data.registration(connectTimeout: BUDGET)),
            data.endpoint(registration: data.registration(destination: otherDestination, connectTimeout: BUDGET.dividedBy(2)))
        ])
        def assembly = sender.@assembly
        def firstClient = assembly.endpoint(data.destination).client()
        def drainingClient = assembly.endpoint(otherDestination).client()
        def firstOriginal = data.original()
        def drainingOriginal = data.original(destination: otherDestination)
        def received = new CompletableFuture<Void>()
        def finishResponse = new CountDownLatch(1)
        data.peer.reply(response(200, '', '{}', true))
        data.peer.reply { OutputStream output ->
            received.complete(null)
            await(finishResponse, 'release the draining response')
            write(output, response(200))
        }

        when:
        data.peer.startAccepting()
        def firstResult = data.send(sender, firstOriginal)
        def reserved = sender.tryReserve(drainingOriginal).orElseThrow()
        def completion = sender.submit(data.submission(reserved).build()).completion().toCompletableFuture()
        await(received, 'request on the draining policy client')
        sender.shutdown()
        withinBudget('terminate the first policy client', {
            firstClient.close(CloseMode.IMMEDIATE)
            firstClient.awaitShutdown(TimeValue.of(BUDGET))
            null
        } as Callable<Void>)
        def firstStatus = firstClient.getStatus()
        def drainingStatus = drainingClient.getStatus()
        def exchangeStillActive = !completion.isDone()
        def cutoverWithOneClientClosed = sender.isTerminated()

        finishResponse.countDown()
        def drained = await(completion, 'original exchange to finish draining')
        def cutoverAfterDrain = sender.awaitTermination(BUDGET)
        data.peer.drain()

        then:
        verifyAll {
            !firstClient.is(drainingClient)
            firstResult instanceof TransportExchange.Received
            firstResult.exchange() == firstOriginal.exchange()
            firstStatus == IOReactorStatus.SHUT_DOWN
            drainingStatus == IOReactorStatus.ACTIVE
            exchangeStillActive
            !cutoverWithOneClientClosed
            drained instanceof TransportExchange.Received
            drained.exchange() == drainingOriginal.exchange()
            drained.executeEntered()
            cutoverAfterDrain
            firstClient.getStatus() == IOReactorStatus.SHUT_DOWN
            drainingClient.getStatus() == IOReactorStatus.SHUT_DOWN
            sender.tryReserve(data.original()).isEmpty()
            data.peer.requests.size() == 2
            data.peer.requests*.start() == [
                "GET ${firstOriginal.request().path()} HTTP/1.1".toString(),
                "GET ${drainingOriginal.request().path()} HTTP/1.1".toString()
            ]
            data.capacityReturnedOnce()
        }

        cleanup:
        finishResponse?.countDown()
        data?.close()
    }
}
