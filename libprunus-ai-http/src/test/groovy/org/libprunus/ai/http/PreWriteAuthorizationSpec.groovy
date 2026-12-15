package org.libprunus.ai.http

import static org.libprunus.ai.protocol.ConnectionAuthorization.Decision.ALLOW

import java.util.concurrent.atomic.AtomicInteger
import org.apache.hc.client5.http.HttpRoute
import org.apache.hc.client5.http.protocol.HttpClientContext
import org.apache.hc.core5.http.EndpointDetails
import org.apache.hc.core5.http.HttpHost
import org.apache.hc.core5.http.HttpRequest
import org.apache.hc.core5.http.ProtocolException
import org.apache.hc.core5.http.message.BasicHttpRequest
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.protocol.ConnectionAuthorization
import org.libprunus.ai.protocol.ProtocolTransport
import spock.lang.Specification

class PreWriteAuthorizationSpec extends Specification {

    private static final InetAddress LOOPBACK = InetAddress.loopbackAddress

    private static final class SelectedConnection extends EndpointDetails {
        long requestCount

        SelectedConnection(SocketAddress remote) {
            super(remote, null, null)
        }

        long getResponseCount() { 0L }

        long getSentBytesCount() { 0L }

        long getReceivedBytesCount() { 0L }
    }

    private enum Unobservable {
        NO_ENDPOINT,
        REMOTE_NOT_INET,
        UNRESOLVED_PEER,
        NO_ROUTE,
        TARGET_HOST_DIFFERS,
        TARGET_PORT_DIFFERS,
        DIRECT_PEER_PORT_DIFFERS,
        PROXY_WITHOUT_AUTHORITY,
        PROXY_AUTHORITY_HOST_DIFFERS,
        PROXY_AUTHORITY_PORT_DIFFERS,
        PROXY_PEER_PORT_DIFFERS

        static final HttpHost TARGET = new HttpHost('http', 'api.example', 8443)
        static final HttpHost PROXY = new HttpHost('http', 'proxy.example', 3128)

        SocketAddress remote() {
            switch (this) {
                case NO_ENDPOINT: return null
                case REMOTE_NOT_INET: return new SocketAddress() {}
                case UNRESOLVED_PEER: return InetSocketAddress.createUnresolved('api.example', 8443)
                case DIRECT_PEER_PORT_DIFFERS: return new InetSocketAddress(InetAddress.loopbackAddress, 8444)
                case PROXY_PEER_PORT_DIFFERS: return new InetSocketAddress(InetAddress.loopbackAddress, 3129)
                case PROXY_WITHOUT_AUTHORITY:
                case PROXY_AUTHORITY_HOST_DIFFERS:
                case PROXY_AUTHORITY_PORT_DIFFERS:
                    return new InetSocketAddress(InetAddress.loopbackAddress, 3128)
                default: return new InetSocketAddress(InetAddress.loopbackAddress, 8443)
            }
        }

        HttpRoute route() {
            switch (this) {
                case NO_ROUTE: return null
                case TARGET_HOST_DIFFERS: return new HttpRoute(new HttpHost('http', 'other.example', 8443))
                case TARGET_PORT_DIFFERS: return new HttpRoute(new HttpHost('http', 'api.example', 8444))
                case PROXY_WITHOUT_AUTHORITY:
                case PROXY_AUTHORITY_HOST_DIFFERS:
                case PROXY_AUTHORITY_PORT_DIFFERS:
                case PROXY_PEER_PORT_DIFFERS:
                    return new HttpRoute(TARGET, null as InetAddress, PROXY, false)
                default: return new HttpRoute(TARGET)
            }
        }

        HttpRequest request() {
            switch (this) {
                case PROXY_AUTHORITY_HOST_DIFFERS:
                    return new BasicHttpRequest('GET', new HttpHost('http', 'other.example', 8443), '/path')
                case PROXY_AUTHORITY_PORT_DIFFERS:
                    return new BasicHttpRequest('GET', new HttpHost('http', 'api.example', 8444), '/path')
                case PROXY_PEER_PORT_DIFFERS:
                    return new BasicHttpRequest('GET', TARGET, '/path')
                default: return new BasicHttpRequest('GET', '/path')
            }
        }
    }

    def "a CONNECT request is never offered to the authorization"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open(registration: data.registration(origin: URI.create('http://api.example:8443')))
        def decisions = new AtomicInteger()
        def exchange = exchangeOf(data, sender, { decisions.incrementAndGet(); ALLOW } as ConnectionAuthorization)
        def context = new HttpExchange.Context(exchange)

        when:
        new PreWriteAuthorization().process(new BasicHttpRequest('CONNECT', 'api.example:8443'), null, context)

        then:
        noExceptionThrown()
        verifyAll {
            decisions.get() == 0
        }

        cleanup:
        exchange?.close()
        data?.close()
    }

    def "a context that does not belong to an exchange passes through without a refusal"() {
        given:
        def foreign = HttpClientContext.create()

        when:
        new PreWriteAuthorization().process(new BasicHttpRequest('GET', '/path'), null, foreign)

        then:
        noExceptionThrown()
        foreign.endpointDetails == null
    }

    def "an unobservable connection (#shape) is refused before the authorization decides"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open(registration: data.registration(origin: URI.create('http://api.example:8443')))
        def decisions = new AtomicInteger()
        def exchange = exchangeOf(data, sender, { decisions.incrementAndGet(); ALLOW } as ConnectionAuthorization)
        def context = new HttpExchange.Context(exchange)
        if (shape.remote() != null) {
            context.setEndpointDetails(new SelectedConnection(shape.remote()))
        }
        if (shape.route() != null) {
            context.setRoute(shape.route())
        }

        when:
        new PreWriteAuthorization().process(shape.request(), null, context)

        then:
        def refusal = thrown(ProtocolException)
        verifyAll {
            refusal.message == 'Connection authorization refused'
            decisions.get() == 0
        }

        cleanup:
        exchange?.close()
        data?.close()

        where:
        shape << Unobservable.values()
    }

    def "a #scheme origin without a port is observed on the scheme default port and a neighbouring peer port is refused"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open(registration: data.registration(origin: URI.create("${scheme}://api.example")))
        def observed = []
        def exchange = exchangeOf(data, sender, { observation ->
            observed.add(observation.resolution().peer())
            ALLOW
        } as ConnectionAuthorization)
        def context = new HttpExchange.Context(exchange)
        def peer = new InetSocketAddress(LOOPBACK, peerPort)
        context.setEndpointDetails(new SelectedConnection(peer))
        context.setRoute(new HttpRoute(new HttpHost(scheme, 'api.example', defaultPort)))

        when:
        def refusal = refusalOf { new PreWriteAuthorization().process(new BasicHttpRequest('GET', '/path'), null, context) }

        then:
        verifyAll {
            (refusal == null) == allowed
            observed == (allowed ? [peer] : [])
        }

        cleanup:
        exchange?.close()
        data?.close()

        where:
        scheme  | defaultPort | peerPort || allowed
        'http'  | 80          | 80       || true
        'http'  | 80          | 81       || false
        'https' | 443         | 443      || true
        'https' | 443         | 444      || false
    }

    def "a selected connection that #change during the decision is refused as changed after an allow"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open(registration: data.registration(origin: URI.create('http://api.example:8443')))
        def decisions = new AtomicInteger()
        def shared = [:]
        def exchange = exchangeOf(data, sender, { observation ->
            decisions.incrementAndGet()
            if (change == 'is replaced') {
                shared.context.setEndpointDetails(new SelectedConnection(shared.selected.remoteAddress))
            } else {
                shared.selected.requestCount = 1
            }
            ALLOW
        } as ConnectionAuthorization)
        def context = new HttpExchange.Context(exchange)
        def selected = new SelectedConnection(new InetSocketAddress(LOOPBACK, 8443))
        shared.context = context
        shared.selected = selected
        context.setEndpointDetails(selected)
        context.setRoute(new HttpRoute(Unobservable.TARGET))

        when:
        new PreWriteAuthorization().process(new BasicHttpRequest('GET', '/path'), null, context)

        then:
        def refusal = thrown(ProtocolException)
        verifyAll {
            refusal.message == 'Selected connection changed'
            decisions.get() == 1
        }

        cleanup:
        exchange?.close()
        data?.close()

        where:
        change << ['is replaced', 'serves another request']
    }

    private static HttpExchange exchangeOf(
        HttpTransportTestData data, ProtocolTransport sender, ConnectionAuthorization authorization) {
        def ticket = sender.tryReserve(data.original()).orElseThrow()
        def submission = data.submission(ticket, authorization: authorization).build()
        def assembly = sender.@assembly
        new HttpExchange(ticket, submission, assembly.endpoint(data.destination), assembly)
    }

    private static ProtocolException refusalOf(Closure action) {
        try {
            action.call()
            null
        } catch (ProtocolException failure) {
            failure
        }
    }
}
