package org.libprunus.ai.credential

import static org.libprunus.ai.credential.fixture.CredentialTestData.model
import static org.libprunus.ai.credential.fixture.CredentialTestData.request

import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialConsumer
import spock.lang.Specification

class HandoffUseSpec extends Specification {

    def "a source exception during a borrow does not propagate or invoke the consumer"() {
        given:
        def selected = model('paper-kite-model')
        int callbacks = 0
        CredentialSource source = Mock()

        when:
        HandoffUse.send(source, selected, { char[] ignored -> callbacks++ } as CredentialConsumer)

        then:
        noExceptionThrown()
        callbacks == 0
        1 * source.useOnce(request(selected), _) >> {
            throw new IllegalStateException('Synthetic source failure')
        }
        0 * source.useOnce(_, _)
    }
}
