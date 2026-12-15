package org.libprunus.ai.identity.fixture

import org.libprunus.ai.identity.AccountId
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.ReceiverId

final class DestinationBindingBuilder {

    EndpointId endpoint = new EndpointId('sample-endpoint')
    ReceiverId receiver = new ReceiverId('sample-receiver')
    AccountId account = new AccountId('sample-account')

    DestinationBinding build() {
        new DestinationBinding(endpoint, receiver, account)
    }
}
