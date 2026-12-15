package org.libprunus.ai.credential

import static org.libprunus.ai.credential.fixture.CredentialTestData.model
import static org.libprunus.ai.credential.fixture.CredentialTestData.request

import org.libprunus.ai.credential.fixture.CredentialFixture
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialConsumer
import org.libprunus.core.credential.CredentialSource.CredentialUseRequest
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class HandoffUseRefreshIntegrationSpec extends Specification {

    def "a model that initially has no material can lend after installation"() {
        given:
        def selected = model('paper-kite-model')
        def fixture = CredentialFixture.create()
        int callbacks = 0
        CredentialConsumer consumer = { char[] ignored -> callbacks++ } as CredentialConsumer

        when:
        def pending = fixture.source().useOnce(request(selected), consumer)
        fixture.install(selected.text(), 'synthetic startup material'.toCharArray())
        def ready = fixture.source().useOnce(request(selected), consumer)

        then:
        verifyAll {
            pending == CredentialUseResult.UNAVAILABLE
            ready == CredentialUseResult.USED
            callbacks == 1
        }
    }

    def "initial #reply lends nothing and a later call can recover"() {
        given:
        def selected = model('paper-kite-model')
        def log = RefusalLogCapture.includingCaseWorkers(RuleRefusal)
        def marker = 'Synthetic source failure'
        int attempts = 0
        def replies = []
        CredentialSource source = Stub()
        source.useOnce(request(selected), _) >> { CredentialUseRequest ignored, CredentialConsumer deliver ->
            if (++attempts == 1) {
                if (reply == UnavailableReply.FAILURE) {
                    throw new IllegalStateException(marker)
                }
                replies.add(CredentialUseResult.UNAVAILABLE)
            } else {
                replies.add(CredentialSource.lend('synthetic recovered material'.toCharArray(), deliver))
            }
            replies.last()
        }
        int callbacks = 0
        CredentialConsumer consumer = { char[] ignored -> callbacks++ } as CredentialConsumer

        when:
        HandoffUse.send(source, selected, consumer)
        def pendingCallbacks = callbacks
        HandoffUse.send(source, selected, consumer)

        then:
        noExceptionThrown()
        verifyAll {
            attempts == 2
            pendingCallbacks == 0
            replies == expected
            callbacks == 1
        }
        if (reply == UnavailableReply.FAILURE) {
            log.assertRefusal(RefusalRule.SOURCE.label(), 'credential use', marker)
        } else {
            assert log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        reply                    || expected
        UnavailableReply.MISSING || [CredentialUseResult.UNAVAILABLE, CredentialUseResult.USED]
        UnavailableReply.FAILURE || [CredentialUseResult.USED]
    }

    def "material can become available and then unavailable again"() {
        given:
        def selected = model('paper-kite-model')
        def fixture = CredentialFixture.create()
        int callbacks = 0
        CredentialConsumer consumer = { char[] ignored -> callbacks++ } as CredentialConsumer

        when:
        def pending = fixture.source().useOnce(request(selected), consumer)
        fixture.install(selected.text(), 'synthetic checked material'.toCharArray())
        def renewed = fixture.source().useOnce(request(selected), consumer)
        fixture.withdraw(selected.text())
        def withdrawn = fixture.source().useOnce(request(selected), consumer)

        then:
        verifyAll {
            pending == CredentialUseResult.UNAVAILABLE
            renewed == CredentialUseResult.USED
            withdrawn == CredentialUseResult.UNAVAILABLE
            callbacks == 1
        }
    }

    private enum UnavailableReply {
        MISSING, FAILURE
    }
}
