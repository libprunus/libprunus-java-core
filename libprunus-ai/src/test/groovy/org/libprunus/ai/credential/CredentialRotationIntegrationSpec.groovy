package org.libprunus.ai.credential

import static org.libprunus.ai.credential.fixture.CredentialTestData.model
import static org.libprunus.ai.credential.fixture.CredentialTestData.request

import org.libprunus.ai.credential.fixture.CredentialFixture
import org.libprunus.ai.identity.ModelKey
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialConsumer
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class CredentialRotationIntegrationSpec extends Specification {

    def "each use receives only the current material and replacement can leave a gap"() {
        given:
        def fixture = CredentialFixture.create()
        def selected = model('paper-kite-model')
        char[] initialMaterial = 'synthetic initial material'.toCharArray()
        char[] rotatedMaterial = 'synthetic rotated material'.toCharArray()
        fixture.install(selected.text(), initialMaterial)

        when:
        def previous = borrow(fixture.source(), selected, initialMaterial)
        fixture.withdraw(selected.text())
        def duringReplacement = borrow(fixture.source(), selected, initialMaterial)
        fixture.install(selected.text(), rotatedMaterial)
        def current = borrow(fixture.source(), selected, rotatedMaterial)

        then:
        verifyAll {
            previous.result == CredentialUseResult.USED
            previous.callbacks == 1
            previous.matched
            duringReplacement.result == CredentialUseResult.UNAVAILABLE
            duringReplacement.callbacks == 0
            current.result == CredentialUseResult.USED
            current.callbacks == 1
            current.matched
        }
    }

    def "withdrawal for one model leaves another model available"() {
        given:
        def fixture = CredentialFixture.create()
        def interrupted = model('paper-kite-model')
        def independent = model('reed-boat-model')
        char[] firstMaterial = 'synthetic interrupted material'.toCharArray()
        char[] otherMaterial = 'synthetic independent material'.toCharArray()
        fixture.install(interrupted.text(), firstMaterial)
        fixture.install(independent.text(), otherMaterial)

        when:
        fixture.withdraw(interrupted.text())
        def blocked = borrow(fixture.source(), interrupted, firstMaterial)
        def available = borrow(fixture.source(), independent, otherMaterial)

        then:
        verifyAll {
            blocked.result == CredentialUseResult.UNAVAILABLE
            blocked.callbacks == 0
            available.result == CredentialUseResult.USED
            available.callbacks == 1
            available.matched
        }
    }

    private static Map borrow(CredentialSource source, ModelKey selected, char[] expected) {
        int callbacks = 0
        boolean matched = false
        def result = source.useOnce(request(selected), {
            char[] material ->
                callbacks++
                matched = Arrays.equals(material, expected)
        } as CredentialConsumer)
        [result: result, callbacks: callbacks, matched: matched]
    }
}
