package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.ISO_8859_1
import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.http.fixture.HttpPeer
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class RedirectOutcomeIntegrationSpec extends Specification {

    def "a redirect retains parsed field pairs and original entity bytes without entering the protocol sink"() {
        given:
        def data = new HttpTransportTestData()
        def next = new HttpPeer()
        def sender = data.open()
        def original = data.original()
        def location = next.origin().resolve('/never-follow')
        def entity = new String([0, -1, 10] as byte[], ISO_8859_1)
        data.peer.reply(response(307, "Location: ${location}\r\nLink:\t  first \t\r\nlink: café\r\n", entity))
        next.reply(response(200))

        when:
        def result = data.send(sender, original)
        closeWithinBudget(sender)
        data.peer.drain()
        next.drain()

        then:
        verifyAll {
            result instanceof TransportExchange.Redirected
            result.exchange() == original.exchange()
            result.redirect().exchange() == original.exchange()
            result.redirect().status() == 307
            result.redirect().headers().collect { [it.name(), it.value()] } == [
                ['Location', location.toString()], ['Link', 'first'], ['link', 'café'],
                ['Content-Length', '3'], ['Connection', 'close']
            ]
            result.redirect().body() == Bytes.copyOf([0, -1, 10] as byte[])
            data.heads.isEmpty()
            data.records.isEmpty()
            data.peer.requests.size() == 1
            next.bytesSeen.get() == 0
        }

        cleanup:
        try {
            data?.close()
        } finally {
            next?.close()
        }
    }

    def "redirect publishes only at or within the effective #budget budget for #scenario"() {
        given:
        def data = new HttpTransportTestData()
        def originalLocation = '/never-follow'
        def fields = "Location: ${originalLocation}\r\nX-Test: café\r\n"
        def parsedHead = fields + 'Content-Length: 4\r\nConnection: close\r\n'
        int representation = parsedHead.getBytes(UTF_8).length
        def route = ReceptionLimits.builder()
            .headerCount(budget == 'count' ? 4 - excess : 4)
            .headerBytes(budget == 'bytes' ? representation - excess : representation)
            .wireBytes(budget == 'entity' ? 4L - excess : 4L).build()
        def group = ReceptionLimits.builder().headerCount(8).headerBytes(65_536).build()
        def sender = data.open(profiles: [route, group])
        def original = data.original()
        data.peer.reply(response(308, fields, 'body'))

        when:
        def result = data.send(sender, original, reception: route)
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            result.exchange() == original.exchange()
            (result instanceof TransportExchange.Redirected) == admitted
            if (admitted) {
                result.redirect().body() == Bytes.copyOf('body'.getBytes(ISO_8859_1))
                result.redirect().headers().size() == 4
            } else {
                result.evidence().problems().contains(ObservationProblem.RECEIVE_LIMIT)
            }
            data.heads.isEmpty()
            data.records.isEmpty()
            data.peer.requests*.start() == ["GET ${original.request().path()} HTTP/1.1".toString()]
        }

        cleanup:
        data?.close()

        where:
        [budget, excess] << [['count', 'bytes', 'entity'], [0, 1]].combinations()
        scenario = excess == 0 ? 'exact bound' : 'one above'
        admitted = excess == 0
    }

    def "the group's configured parser rejects a header count above its envelope before projection"() {
        given:
        def data = new HttpTransportTestData()
        def limit = ReceptionLimits.builder().headerCount(2).build()
        def sender = data.open(profiles: [limit])
        def original = data.original()
        data.peer.reply(response(302, 'Location: /never-follow\r\n'))

        when:
        def result = data.send(sender, original, reception: limit)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            !(result instanceof TransportExchange.Redirected)
            data.heads.isEmpty()
            data.records.isEmpty()
            data.peer.requests.size() == 1
        }

        cleanup:
        data?.close()
    }

    def "the raised group count guard admits its exact cap and refuses the following field"() {
        given:
        def data = new HttpTransportTestData()
        def limit = ReceptionLimits.builder().headerCount(101).build()
        def sender = data.open(profiles: [limit])
        def original = data.original()
        data.peer.reply(response(302, 'X-Field: x\r\n' * (99 + excess), ''))

        when:
        def result = data.send(sender, original, reception: limit)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            (result instanceof TransportExchange.Redirected) == (excess == 0)
            if (excess == 0) {
                result.redirect().headers().size() == 101
            }
            data.heads.isEmpty()
            data.records.isEmpty()
            data.peer.requests.size() == 1
        }

        cleanup:
        data?.close()

        where:
        excess << [0, 1]
    }

    def "the #profile parser line envelope limits the response before a partial value is published"() {
        given:
        def data = new HttpTransportTestData()
        def limit = ReceptionLimits.builder().headerBytes(cap).build()
        def sender = data.open(profiles: [limit])
        def original = data.original()
        def field = 'x' * length
        data.peer.reply(response(302, "X: ${field}\r\n", ''))

        when:
        def result = data.send(sender, original, reception: limit)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            (result instanceof TransportExchange.Redirected) == admitted
            if (admitted) {
                result.redirect().headers().first().value().length() == length
            }
            data.heads.isEmpty()
            data.records.isEmpty()
            data.peer.requests.size() == 1
        }

        cleanup:
        data?.close()

        where:
        profile              | cap    | length || admitted
        'below default line' | 1_024  | 100    || true
        'above default line' | 40_000 | 35_000 || true
        'over raised line'   | 40_000 | 40_001 || false
    }
}
