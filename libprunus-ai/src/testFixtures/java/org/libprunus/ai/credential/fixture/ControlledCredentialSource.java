package org.libprunus.ai.credential.fixture;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.credential.CredentialSource;

final class ControlledCredentialSource implements CredentialSource {
    private final Map<String, char[]> materials = new HashMap<>();

    synchronized void install(String model, char[] material) {
        clear(materials.put(model, material.clone()));
    }

    synchronized void withdraw(String model) {
        clear(materials.remove(model));
    }

    private static void clear(char @Nullable [] previous) {
        if (previous != null) Arrays.fill(previous, Character.MIN_VALUE);
    }

    @Override
    public CredentialUseResult useOnce(CredentialUseRequest request, CredentialConsumer consumer) {
        String model = request.binding().recipient();
        char[] copy;
        synchronized (this) {
            var installed = materials.get(model);
            if (installed == null) return CredentialUseResult.UNAVAILABLE;
            copy = installed.clone();
        }
        return CredentialSource.lend(copy, consumer);
    }

    @Override
    public String toString() {
        return "ControlledCredentialSource";
    }
}
