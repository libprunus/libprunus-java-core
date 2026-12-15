package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget

import org.libprunus.ai.http.fixture.HttpPeer
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.IdlePoolObserver
import org.libprunus.ai.identity.AccountId
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.protocol.TransportSubmission
import org.libprunus.ai.wire.HttpMethod
import spock.lang.Specification

class HttpExchangeSubmissionIntegrationSpec extends Specification {

    private enum SubmissionMethod {
        GET {
            TransportExchange submit(ExchangeSender sender, TransportSubmission submission) { sender.submit(submission) }
        },
        HEAD {
            TransportExchange submit(ExchangeSender sender, TransportSubmission submission) { sender.submitHead(submission) }
        }

        abstract TransportExchange submit(ExchangeSender sender, TransportSubmission submission)
    }

    private enum RedirectTarget {
        SAME_ORIGIN('same-origin') {
            URI origin(HttpPeer first, HttpPeer next) { first.origin() }
        },
        CROSS_ORIGIN('cross-origin') {
            URI origin(HttpPeer first, HttpPeer next) { next.origin() }
        }

        private final String label

        RedirectTarget(String label) {
            this.label = label
        }

        abstract URI origin(HttpPeer first, HttpPeer next)

        @Override
        String toString() { label }
    }

    def "a rejected proxy host prevents publishing the sender and closes the owned assembly inputs"() {
        given:
        def data = new HttpTransportTestData()
        def credentials = data.publication('assembly-loan-canary'.toCharArray())
        def proxyAddress = InetAddress.getByAddress('127.0.0.1 ', HttpPeer.LOOPBACK.address)
        def proxy = new InetSocketAddress(proxyAddress, data.peer.port())
        def configuration = data.configuration(
            registration: data.registration(proxy: proxy, credentials: true), credentials: credentials).build()
        def unpublished = null

        when:
        unpublished = HttpTransportTestData.factory().open(configuration)

        then:
        thrown(IllegalArgumentException)
        data.peer.drain()
        verifyAll {
            unpublished == null
            data.time.isShutdown()
            data.borrowCount.get() == 0
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        try {
            closeWithinBudget(unpublished)
        } finally {
            data?.close()
        }
    }

    def "a reused #method whose peer drops the response is never submitted on another socket"() {
        given:
        def data = new HttpTransportTestData()
        def pool = new IdlePoolObserver(data.peer.origin())
        ExchangeSender sender = (ExchangeSender) data.open()
        def warmup = data.original()
        def lost = data.original()
        data.peer.reply(response(200, '', '{}', true))
        data.peer.dropResponse()
        data.peer.reply(response(200))

        when:
        def first = data.send(sender, warmup)
        pool.awaitIdle()
        def ticket = sender.tryReserve(lost).orElseThrow()
        def submission = data.submission(ticket).build()
        def exchange = method.submit(sender, submission)
        def second = await(exchange.completion().toCompletableFuture())
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            first instanceof TransportExchange.Received
            second instanceof TransportExchange.Uncertain
            second.exchange() == lost.exchange()
            second.executeEntered()
            data.peer.requests*.connectionNumber() == [1, 1]
            data.peer.requests*.start() == [
                "GET ${warmup.request().path()} HTTP/1.1".toString(),
                "${method} ${lost.request().path()} HTTP/1.1".toString()
            ]
            data.peer.requests.last().body().length == 0
            lost.request().method() == HttpMethod.GET
            HttpMethod.values().every { it.name() != 'HEAD' }
            data.capacityReturnedOnce()
        }

        cleanup:
        try {
            pool?.close()
        } finally {
            data?.close()
        }

        where:
        method << SubmissionMethod.values()
    }

    def "internal HEAD preserves the frozen target and ends at the response head"() {
        given:
        def data = new HttpTransportTestData()
        ExchangeSender sender = (ExchangeSender) data.open()
        def original = data.original(request: data.request('/head?kind=metadata'))
        def ticket = sender.tryReserve(original).orElseThrow()
        data.peer.reply('HTTP/1.1 200 Test\r\nContent-Length: 17\r\nConnection: close\r\n\r\n')

        when:
        def result = await(sender.submitHead(data.submission(ticket).build()).completion().toCompletableFuture())
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            result.executeEntered()
            data.heads*.status() == [200]
            data.heads.first().headers().collect { [it.name(), it.value()] }.contains(['Content-Length', '17'])
            data.records.isEmpty()
            result.wireBytesAdmitted() == 0
            data.peer.requests*.start() == ['HEAD /head?kind=metadata HTTP/1.1']
            data.peer.requests.first().body().length == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "the real client leaves a #target redirect unfollowed"() {
        given:
        def data = new HttpTransportTestData()
        def next = new HttpPeer()
        def sender = data.open()
        def original = data.original()
        def location = target.origin(data.peer, next).resolve('/second-leg')
        data.peer.reply(response(307, "Location: ${location}\r\n", '', true))
        data.peer.reply(response(200))
        next.reply(response(200))

        when:
        def result = data.send(sender, original)
        closeWithinBudget(sender)
        data.peer.drain()
        next.drain()

        then:
        verifyAll {
            result instanceof TransportExchange.Redirected
            result.redirect().exchange() == original.exchange()
            data.peer.requests*.start() == ["GET ${original.request().path()} HTTP/1.1".toString()]
            next.bytesSeen.get() == 0
        }

        cleanup:
        try {
            data?.close()
        } finally {
            next?.close()
        }

        where:
        target << RedirectTarget.values()
    }

    def "an explicitly submitted cross-origin exchange borrows only that origin's credential"() {
        given:
        def data = new HttpTransportTestData()
        def next = new HttpPeer()
        def other = new DestinationBinding(
            new EndpointId('other-endpoint'), new ReceiverId('other-receiver'), new AccountId('other-account'))
        def firstAuth = 'first-origin-canary'
        def nextAuth = 'next-origin-canary'
        def firstCredentials = data.publication(firstAuth.toCharArray())
        def nextCredentials = data.publication(nextAuth.toCharArray())
        def sender = data.open(endpoints: [
            data.endpoint(registration: data.registration(credentials: true), credentials: firstCredentials),
            data.endpoint(registration: data.registration(destination: other, origin: next.origin(), credentials: true),
                credentials: nextCredentials)
        ])
        def original = data.original()
        def independent = data.original(destination: other, request: data.request('/explicit-next-leg'))
        data.peer.reply(response(307, "Location: ${next.origin().resolve('/redirect-target')}\r\n", ''))
        next.reply(response(200))
        next.reply(response(200))

        when:
        def redirect = data.send(sender, original)
        def received = data.send(sender, independent)
        closeWithinBudget(sender)
        data.peer.drain()
        next.drain()

        then:
        boolean firstCredentialMatches = data.peer.requests.first().values('Authorization') == ['Bearer ' + firstAuth]
        boolean nextCredentialMatches = next.requests.first().values('Authorization') == ['Bearer ' + nextAuth]
        verifyAll {
            redirect instanceof TransportExchange.Redirected
            redirect.exchange() == original.exchange()
            received instanceof TransportExchange.Received
            received.exchange() == independent.exchange()
            data.peer.requests.size() == 1
            next.requests*.start() == ['GET /explicit-next-leg HTTP/1.1']
            firstCredentialMatches
            nextCredentialMatches
            data.borrowCount.get() == 2
        }

        cleanup:
        try {
            data?.close()
        } finally {
            next?.close()
        }
    }
}
