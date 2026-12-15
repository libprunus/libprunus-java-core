package org.libprunus.ai.client;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.io.IOException;
import java.util.Properties;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.AdapterName;
import org.libprunus.ai.catalog.AdapterVersion;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.ProtocolTransportFactory;

final class ClientArtifacts {
    private ClientArtifacts() {}

    static final AdapterIdentity TRANSPORT = new AdapterIdentity(new AdapterName("libprunus-ai-http"), version());

    static ProtocolTransportFactory transport() {
        try {
            var providers =
                    ServiceLoader.load(ProtocolTransportFactory.class).stream().iterator();
            if (!providers.hasNext()) {
                throw DEFAULT.invalid(
                        RefusalRule.NOT_CONFIGURED, "transport provider", "Transport provider is missing");
            }
            var entry = providers.next();
            if (providers.hasNext()) {
                throw DEFAULT.invalid(RefusalRule.DUPLICATE, "transport provider", "Transport provider is ambiguous");
            }
            var factory = entry.get();
            if (!TRANSPORT.equals(factory.artifact())) {
                throw DEFAULT.invalid(RefusalRule.BINDING, "transport artifact", "Transport artifact does not match");
            }
            return factory;
        } catch (ServiceConfigurationError error) {
            throw DEFAULT.invalid(RefusalRule.FAILED, "transport provider", "Transport provider could not be loaded");
        }
    }

    private static AdapterVersion version() {
        var properties = new Properties();
        try (var stream = ModelClient.class.getResourceAsStream("artifact.properties")) {
            if (stream == null) {
                throw new IllegalStateException("Client artifact metadata is missing");
            }
            properties.load(stream);
            return new AdapterVersion(properties.getProperty("version"));
        } catch (IOException unreadable) {
            throw new IllegalStateException("Client artifact metadata could not be read");
        }
    }
}
