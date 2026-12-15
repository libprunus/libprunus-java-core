package org.libprunus.ai.identity.fixture

final class RegisteredIdentifierBoundary {
    static final String AT_CAP = 'R' * 256
    static final String OVER_CAP = AT_CAP + 'R'
    static final String UNICODE_WITH_SPACES = 'Café 東京'

    private RegisteredIdentifierBoundary() {
    }

}
