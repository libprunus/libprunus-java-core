package org.libprunus.ai.credential.fixture

import static org.libprunus.ai.credential.fixture.CredentialTestData.model
import static org.libprunus.ai.credential.fixture.CredentialTestData.request

import java.util.concurrent.atomic.AtomicReference
import org.libprunus.core.credential.CredentialSource.CredentialConsumer
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class ControlledCredentialSourceSpec extends Specification {

    def "an equivalent model resolves the material and a sibling remains unavailable and redacted"() {
        given:
        def installed = model('paper-kite-model')
        def fixture = CredentialFixture.create()
        char[] expected = 'synthetic instrument material'.toCharArray()
        fixture.install(installed.text(), expected)
        def equivalent = request(model(installed.text()))
        def sibling = request(model('reed-boat-model'))
        boolean matched = false

        when:
        def matching = fixture.source().useOnce(equivalent, { char[] material ->
            matched = Arrays.equals(material, expected)
        } as CredentialConsumer)
        def missing = fixture.source().useOnce(sibling, { char[] ignored ->
            throw new AssertionError('Unexpected sibling callback')
        } as CredentialConsumer)
        def displayed = equivalent.binding().toString()

        then:
        verifyAll {
            matching == CredentialUseResult.USED
            matched
            missing == CredentialUseResult.UNAVAILABLE
            displayed == 'CredentialBinding'
        }
    }

    def "one successful use lends matching material once and clears the borrowed buffer before returning"() {
        given:
        def fixture = CredentialFixture.create()
        def candidate = model('paper-kite-model')
        char[] expected = 'synthetic callback material'.toCharArray()
        fixture.install(candidate.text(), Arrays.copyOf(expected, expected.length))
        int callbacks = 0
        boolean matched = false
        def borrowed = new AtomicReference<char[]>()

        when:
        def result = fixture.source().useOnce(request(candidate), {
            char[] material ->
                callbacks++
                matched = Arrays.equals(material, expected)
                borrowed.set(material)
        } as CredentialConsumer)

        then:
        verifyAll {
            result == CredentialUseResult.USED
            callbacks == 1
            matched
            cleared(borrowed.get(), expected.length)
        }
    }

    def "a model without material yields UNAVAILABLE and invokes no consumer"() {
        given:
        def fixture = CredentialFixture.create()
        def candidate = model('paper-kite-model')
        fixture.withdraw(candidate.text())
        int callbacks = 0

        when:
        def result = fixture.source().useOnce(request(candidate), {
            char[] ignored -> callbacks++
        } as CredentialConsumer)

        then:
        verifyAll {
            result == CredentialUseResult.UNAVAILABLE
            callbacks == 0
        }
    }

    def "when the consumer throws the fixture returns UNAVAILABLE and clears the borrowed buffer"() {
        given:
        def fixture = CredentialFixture.create()
        def candidate = model('paper-kite-model')
        char[] expected = 'synthetic rejected callback material'.toCharArray()
        fixture.install(candidate.text(), Arrays.copyOf(expected, expected.length))
        def borrowed = new AtomicReference<char[]>()
        int callbacks = 0

        when:
        def result = fixture.source().useOnce(request(candidate), {
            char[] material ->
                callbacks++
                borrowed.set(material)
                throw new IllegalStateException('synthetic consumer refused material')
        } as CredentialConsumer)

        then:
        verifyAll {
            result == CredentialUseResult.UNAVAILABLE
            callbacks == 1
            cleared(borrowed.get(), expected.length)
        }
    }

    private static boolean cleared(char[] material, int expectedLength) {
        material != null && material.length == expectedLength &&
            material.every { character -> character == Character.MIN_VALUE }
    }
}
