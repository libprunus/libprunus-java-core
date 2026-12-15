package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.protocol.TransportSubmission.PreExecuteDecision.ALLOW

import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class HttpCredentialFreshnessIntegrationSpec extends Specification {
    def "an unavailable source after a successful send refuses both the next loan and send"() {
        given:
        def data = new HttpTransportTestData()
        def source = Mock(CredentialSource)
        def use = new CredentialSource.Use(CredentialSource.Purpose.MODEL, CredentialSource.Binding.model('local-proof'))
        def executed = new AtomicInteger()
        data.peer.reply(response(200))

        when:
        def sender = data.open(registration: data.registration(credentials: true), credentials: source)
        def eligible = data.send(sender, data.original(preExecute: { executed.incrementAndGet(); ALLOW }))
        def sentBytes = data.peer.bytesSeen.get()
        def unavailableLoan = source.useOnce(use, { data.borrowCount.incrementAndGet() })
        def unavailable = data.send(sender, data.original(preExecute: { executed.incrementAndGet(); ALLOW }))
        data.closeAndDrain(sender)

        then:
        verifyAll {
            eligible instanceof TransportExchange.Received
            eligible.executeEntered()
            unavailableLoan == CredentialUseResult.UNAVAILABLE
            unavailable instanceof TransportExchange.StoppedBeforeHandoff
            unavailable.reason() == HandoffStopReason.CREDENTIALS
            !unavailable.executeEntered()
            executed.get() == 1
            data.borrowCount.get() == 0
            data.peer.requests.size() == 1
            sentBytes > 0
            data.peer.bytesSeen.get() == sentBytes
            data.peer.requests.first().values('Authorization') == ['Bearer current-marker']
            data.capacityReturnedOnce()
        }
        1 * source.useOnce(use, _) >> { request, consumer ->
            consumer.use('current-marker'.toCharArray())
            CredentialUseResult.USED
        }
        2 * source.useOnce(use, _) >> CredentialUseResult.UNAVAILABLE
        0 * source._

        cleanup:
        data?.close()
    }
}
