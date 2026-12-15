package org.libprunus.ai.credential

import static org.libprunus.ai.credential.fixture.CredentialTestData.model
import static org.libprunus.ai.credential.fixture.CredentialTestData.request
import static org.libprunus.ai.credential.fixture.FixtureWorkers.result
import static org.libprunus.ai.credential.fixture.FixtureWorkers.usingWorkers
import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.awaitSignal

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import org.libprunus.ai.credential.fixture.CredentialFixture
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialConsumer
import org.libprunus.core.credential.CredentialSource.CredentialUseRequest
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class HandoffUsePushIntegrationSpec extends Specification {

    def "a retained callback stays redacted and refuses both calls after an unavailable return"() {
        given:
        def selected = model('paper-kite-model')
        def callback = new AtomicReference<CredentialConsumer>()
        def marker = 'synthetic retained material'
        CredentialUseResult loan
        CredentialSource source = Stub()
        source.useOnce(request(selected), _) >> { CredentialUseRequest ignored, CredentialConsumer consumer ->
            callback.set(consumer)
            loan = CredentialUseResult.UNAVAILABLE
        }
        int callbacks = 0

        when:
        HandoffUse.send(source, selected, { char[] ignored -> callbacks++ } as CredentialConsumer)
        def retained = callback.get()
        retained.use(marker.toCharArray())
        retained.use(marker.toCharArray())
        def rendering = retained.toString()

        then:
        verifyAll {
            loan == CredentialUseResult.UNAVAILABLE
            callbacks == 0
            rendering == Objects.toIdentityString(retained)
            !rendering.contains(marker)
        }
    }

    def "material becomes available on the same model after the worker is released"() {
        given:
        def selected = model('paper-kite-model')
        def fixture = CredentialFixture.create()
        def entered = new CountDownLatch(1)
        int callbacks = 0
        CredentialConsumer consumer = { char[] ignored -> callbacks++ } as CredentialConsumer

        when:
        def blocked = usingWorkers { workers ->
            def release = workers.releaseOnClose()
            def replacing = workers.start('replace-material', {
                entered.countDown()
                awaitSignal(release, 'material replacement')
                fixture.install(selected.text(), 'synthetic retained material'.toCharArray())
                return null
            } as Callable)
            awaitSignal(entered, 'entry to replacement')
            def pending = fixture.source().useOnce(request(selected), consumer)
            release.countDown()
            result(replacing)
            pending
        }
        def recovered = fixture.source().useOnce(request(selected), consumer)

        then:
        verifyAll {
            blocked == CredentialUseResult.UNAVAILABLE
            recovered == CredentialUseResult.USED
            callbacks == 1
        }
    }
}
