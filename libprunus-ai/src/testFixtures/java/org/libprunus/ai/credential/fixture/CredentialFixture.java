package org.libprunus.ai.credential.fixture;

import org.libprunus.core.credential.CredentialSource;

public final class CredentialFixture {
    private final ControlledCredentialSource source = new ControlledCredentialSource();

    private CredentialFixture() {}

    public static CredentialFixture create() {
        return new CredentialFixture();
    }

    public CredentialSource source() {
        return source;
    }

    public void install(String model, char[] material) {
        source.install(model, material);
    }

    public void withdraw(String model) {
        source.withdraw(model);
    }

    @Override
    public String toString() {
        return "CredentialFixture";
    }
}
