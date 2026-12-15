package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpTransportTestData.transportBounds

import java.security.KeyStore
import org.libprunus.ai.client.fixture.LoopbackTls
import org.libprunus.ai.http.fixture.HttpPeer
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class HttpEndpointTlsIntegrationSpec extends Specification {
    def "two endpoints with distinct TLS contexts of the same trust anchors get separate clients and each completes one request over its own TLS connection"() {
        given:
        def tls = LoopbackTls.forAddress(HttpPeer.LOOPBACK)
        def matchingTrust = KeyStore.getInstance('PKCS12')
        matchingTrust.load(null, null)
        matchingTrust.setCertificateEntry('loopback', tls.trust().getCertificate('loopback'))
        def peer = HttpPeer.tls(tls.serverContext())
        def data = new HttpTransportTestData(transportBounds().build(), peer)
        def alternate = new DestinationBinding(new EndpointId('tls-alternate'), data.destination.receiver(), data.destination.account())
        def first = data.endpoint(tlsTrust: tls.trust())
        def second = data.endpoint(registration: data.registration(destination: alternate), tlsTrust: matchingTrust)
        peer.reply(response(200, '', '{}', true))
        peer.reply(response(200, '', '{}', true))

        when:
        def sender = data.open(endpoints: [first, second])
        def assembly = sender.assembly
        def firstClient = assembly.endpoint(data.destination).client()
        def secondClient = assembly.endpoint(alternate).client()
        def firstResult = data.send(sender, data.original())
        def secondResult = data.send(sender, data.original(destination: alternate))
        data.closeAndDrain(sender)

        then:
        verifyAll {
            !firstClient.is(secondClient)
            firstResult instanceof TransportExchange.Received
            secondResult instanceof TransportExchange.Received
            peer.tlsAttempts.get() == 2
            peer.requests*.connectionNumber() == [1, 2]
            data.capacityReturnedOnce()
        }

        cleanup:
        if (data != null) {
            data.close()
        } else {
            peer?.close()
        }
    }
}
