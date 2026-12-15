package org.libprunus.core.log.runtime.fixture

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.core.log.runtime.AbstractLogConfig

final class BindingServiceConfiguration {

    static void write(Path classpathRoot, String providerClassName) {
        def serviceDirectory = Files.createDirectories(classpathRoot.resolve("META-INF/services"))
        Files.writeString(serviceDirectory.resolve(AbstractLogConfig.name), providerClassName + "\n")
    }

    private BindingServiceConfiguration() {}
}
