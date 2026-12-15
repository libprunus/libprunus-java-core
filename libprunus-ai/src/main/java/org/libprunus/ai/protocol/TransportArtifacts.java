package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.io.IOException;
import java.util.Properties;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.AdapterName;
import org.libprunus.ai.catalog.AdapterVersion;

final class TransportArtifacts {
    static final ClassValue<AdapterIdentity> BY_FACTORY = new ClassValue<>() {
        @Override
        protected AdapterIdentity computeValue(Class<?> factory) {
            var metadata = new Properties();
            try (var stream = factory.getResourceAsStream("artifact.properties")) {
                metadata.load(require(stream, "transport artifact metadata", DEFAULT));
            } catch (IOException failure) {
                throw new IllegalStateException("Transport artifact metadata is unavailable");
            }
            return new AdapterIdentity(
                    new AdapterName(require(metadata.getProperty("name"), "adapter name", DEFAULT)),
                    new AdapterVersion(require(metadata.getProperty("version"), "adapter version", DEFAULT)));
        }
    };

    private TransportArtifacts() {}
}
