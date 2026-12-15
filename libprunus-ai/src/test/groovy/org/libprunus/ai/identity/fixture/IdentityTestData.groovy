package org.libprunus.ai.identity.fixture

import org.libprunus.ai.identity.AccountId
import org.libprunus.ai.identity.DescriptorId
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.ModelIdentity
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.ModelRevision
import org.libprunus.ai.identity.ReceiverId

final class IdentityTestData {
    static DestinationBinding destination(Map overrides = [:]) {
        def values = [
            endpoint: new EndpointId('paper-kite-endpoint'),
            receiver: new ReceiverId('paper-kite-receiver'),
            account : new AccountId('paper-kite-account')
        ] + overrides
        new DestinationBinding(values.endpoint, values.receiver, values.account)
    }

    static ModelIdentity model() {
        new ModelIdentity(
            new ModelKey('paper-kite-model'),
            new ModelRevision('paper-kite-revision'),
            new DescriptorId('paper-kite-descriptor')
        )
    }
}
