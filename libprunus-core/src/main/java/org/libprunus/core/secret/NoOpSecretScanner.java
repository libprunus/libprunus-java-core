package org.libprunus.core.secret;

import java.util.Optional;

enum NoOpSecretScanner implements SecretScanner {
    INSTANCE;

    private static final Result PASS = new Result(Decision.ALLOWED, Optional.empty());

    @Override
    public Result scan(Input input) {
        return PASS;
    }
}
