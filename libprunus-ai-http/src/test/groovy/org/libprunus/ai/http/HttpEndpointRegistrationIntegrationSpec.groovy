package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.protocol.TransportSubmission.PreExecuteDecision.ALLOW

import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.protocol.TransportSubmission
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialConsumer
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class HttpEndpointRegistrationIntegrationSpec extends Specification {
    private enum ForbiddenOrigin {
        SCHEME, USER_INFO, QUERY, FRAGMENT, ENCODED_CONTROL, ZERO_PORT, EXCESS_PORT, RELATIVE

        URI at(URI origin) {
            switch (this) {
                case SCHEME -> URI.create("ftp://${origin.rawAuthority}")
                case USER_INFO -> URI.create("http://caller@${origin.rawAuthority}")
                case QUERY -> URI.create("${origin}?mode=other")
                case FRAGMENT -> origin.resolve('#part')
                case ENCODED_CONTROL -> origin.resolve('/%0A')
                case ZERO_PORT -> URI.create("http://${origin.host}:0")
                case EXCESS_PORT -> URI.create("http://${origin.host}:65536")
                case RELATIVE -> URI.create("//${origin.rawAuthority}")
            }
        }
    }

    def "the packaged transport sends to the registered origin with its registered source"() {
        given:
        def data = new HttpTransportTestData()
        def source = Mock(CredentialSource)
        def executions = new AtomicInteger()
        def original = data.original(preExecute: { executions.incrementAndGet(); ALLOW })
        def origin = URI.create(data.peer.origin().toString() + basePath)
        data.peer.reply(response(200))

        when:
        def result = registerAndSend(data, origin, original, source)
        data.peer.drain()

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.executeEntered()
            executions.get() == 1
            data.peer.requests.size() == 1
            data.peer.requests.first().start() == requestLine
            data.peer.requests.first().values('Authorization') == ['Bearer wire-marker']
            data.capacityReturnedOnce()
        }
        1 * source.useOnce(_, _) >> { _, CredentialConsumer consumer ->
            consumer.use('wire-marker'.toCharArray())
            CredentialUseResult.USED
        }
        0 * source._

        cleanup:
        data?.close()

        where:
        basePath || requestLine
        ''       || 'GET /exchange-1 HTTP/1.1'
        '/route' || 'GET /route/exchange-1 HTTP/1.1'
    }

    def "the packaged transport refuses a #form origin before contacting the source or peer"() {
        given:
        def data = new HttpTransportTestData()
        def source = Mock(CredentialSource)
        def executions = new AtomicInteger()
        def original = data.original(preExecute: { executions.incrementAndGet(); ALLOW })
        def origin = form.at(data.peer.origin())

        when:
        registerAndSend(data, origin, original, source)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == (form == ForbiddenOrigin.SCHEME ? 'Unsupported endpoint origin scheme' : 'Invalid endpoint origin')
            executions.get() == 0
            data.peer.requests.isEmpty()
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }
        0 * source._

        cleanup:
        data?.close()

        where:
        form << ForbiddenOrigin.values()
    }

    private static TransportExchange.Result registerAndSend(HttpTransportTestData data, URI origin,
                                                            TransportSubmission.OriginalAttempt original,
                                                            CredentialSource source) {
        def registration = data.registration(origin: origin, credentials: true)
        def sender = data.open(registration: registration, credentials: source)
        data.send(sender, original)
    }
}
