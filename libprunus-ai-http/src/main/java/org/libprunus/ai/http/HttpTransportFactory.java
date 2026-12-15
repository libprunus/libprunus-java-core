package org.libprunus.ai.http;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.protocol.ProtocolTransport;
import org.libprunus.ai.protocol.ProtocolTransportFactory;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class HttpTransportFactory implements ProtocolTransportFactory {

    @NotApi
    @Override
    public ProtocolTransport open(TransportConfiguration configuration) {
        return ExchangeSender.open(require(configuration, "transport configuration", DEFAULT));
    }
}
