package org.libprunus.core.log.runtime

final class LogRuntimeTestSupport {

    static void resetBinding() {
        LogRuntime.boundConfig = AbstractLogConfig.DEFAULT
        LogRuntime.boundMaxMessageLength = AbstractLogConfig.DEFAULT.maxMessageLength
        LogRuntime.bindingInitialized = false
        def resetConfig = new LogRuntimeConfig(true)
        LogRuntime.activeConfigSupplier = { resetConfig }
    }

    private LogRuntimeTestSupport() {
        throw new UnsupportedOperationException()
    }
}
