package org.libprunus.ai.credential.fixture

import org.libprunus.ai.identity.ModelKey
import org.libprunus.core.credential.CredentialSource

final class CredentialTestData {
    static ModelKey model(String text) {
        new ModelKey(text)
    }

    static CredentialSource.Use request(ModelKey model) {
        new CredentialSource.Use(CredentialSource.Purpose.MODEL, CredentialSource.Binding.model(model.text()))
    }
}
