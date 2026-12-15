package org.libprunus.core.config;

import java.util.Objects;
import org.libprunus.core.log.runtime.LogRuntime;

public final class ConfigurationRepository {

    private volatile CoreRuntimeConfig currentSnapshot;

    public ConfigurationRepository(CoreRuntimeConfig initialConfig) {
        this.currentSnapshot = Objects.requireNonNull(initialConfig, "initialConfig must not be null");
        LogRuntime.linkToDataPlane(() -> getGlobalSnapshot().log());
    }

    CoreRuntimeConfig getGlobalSnapshot() {
        return currentSnapshot;
    }

    public void refresh(CoreRuntimeConfig newConfig) {
        currentSnapshot = Objects.requireNonNull(newConfig, "newConfig must not be null");
    }
}
