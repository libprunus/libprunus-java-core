package org.libprunus.ai.construction.fixture

enum ConstructionEntryPoint {
    DEFAULT,
    CONFIGURED

    def invoke(Closure defaultEntry, Closure configuredEntry) {
        switch (this) {
            case DEFAULT: return defaultEntry.call()
            case CONFIGURED: return configuredEntry.call()
        }
        throw new AssertionError(this)
    }
}
