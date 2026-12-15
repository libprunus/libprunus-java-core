package org.libprunus.ai.identity.fixture

import org.libprunus.ai.identity.DescriptorId
import org.libprunus.ai.identity.ModelIdentity
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.ModelRevision

final class ModelIdentityBuilder {

    ModelKey key = new ModelKey('sample-model')
    ModelRevision revision = new ModelRevision('sample-revision')
    DescriptorId descriptor = new DescriptorId('sample-descriptor')

    ModelIdentity build() {
        new ModelIdentity(key, revision, descriptor)
    }
}
