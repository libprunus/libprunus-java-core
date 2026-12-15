package org.libprunus.ai.identity

import org.libprunus.ai.identity.fixture.DestinationBindingBuilder
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class DestinationBindingSpec extends Specification {

    def "constructing a destination binding retains the supplied endpoint, receiver, and account"() {
        given:
        def endpoint = new EndpointId('cedar-endpoint')
        def receiver = new ReceiverId('cedar-receiver')
        def account = new AccountId('cedar-account')
        def builder = new DestinationBindingBuilder(endpoint: endpoint, receiver: receiver, account: account)

        when:
        def binding = builder.build()

        then:
        verifyAll {
            binding.endpoint() == endpoint
            binding.receiver() == receiver
            binding.account() == account
        }
    }

    def "constructing a destination binding with a null #component emits one required-field refusal"() {
        given:
        def builder = new DestinationBindingBuilder()
        component.omit(builder)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        component          || subject    | message
        Component.ENDPOINT || 'endpoint' | 'Endpoint is required'
        Component.RECEIVER || 'receiver' | 'Receiver is required'
        Component.ACCOUNT  || 'account'  | 'Account is required'
    }
    private enum Component {
        ENDPOINT, RECEIVER, ACCOUNT

        void omit(DestinationBindingBuilder builder) {
            switch (this) {
                case ENDPOINT:
                    builder.endpoint = null
                    return
                case RECEIVER:
                    builder.receiver = null
                    return
                case ACCOUNT:
                    builder.account = null
                    return
            }
            throw new AssertionError(this)
        }
    }
}
