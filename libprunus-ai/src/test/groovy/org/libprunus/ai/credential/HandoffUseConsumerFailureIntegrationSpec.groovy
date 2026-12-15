package org.libprunus.ai.credential

import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class HandoffUseConsumerFailureIntegrationSpec extends Specification {
    def "an arbitrary exception from the Bearer consumer ends the borrow with one safe refusal and no handoff"() {
        given:
        char[] buffer = 'synthetic-token'.toCharArray()
        int handoffs = 0
        CredentialSource source = { request, consumer ->
            consumer.use(buffer)
            CredentialUseResult.USED
        }
        def prepare = { char[] material -> throw new IllegalStateException('synthetic consumer failure') }
        def log = new RefusalLogCapture()

        when:
        HandoffUse.send(source, new ModelKey('local-proof'), { char[] material ->
            prepare(material)
            handoffs++
        })

        then:
        noExceptionThrown()
        verifyAll {
            handoffs == 0
            Arrays.equals(buffer, new char[buffer.length])
        }
        log.assertRefusal(RefusalRule.SOURCE.label(), 'credential use', 'synthetic consumer failure', 'synthetic-token')

        cleanup:
        log?.close()
    }
}
