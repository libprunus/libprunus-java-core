package org.libprunus.ai.batch;

import java.time.Clock;
import org.libprunus.ai.catalog.ModelCatalog;
import org.libprunus.ai.protocol.ProtocolCompiler.CompiledProtocols;
import org.libprunus.ai.protocol.ProtocolTransport;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.core.annotation.NotApi;

@NotApi
public record BatchClientAssembly(
        ModelCatalog catalog,
        CompiledProtocols protocols,
        TransportConfiguration configuration,
        ProtocolTransport transport,
        Authorities authorities,
        Clock clock) {

    @NotApi
    public record Authorities(BatchAttemptAuthority attempts, BatchReadAuthority reads) {}

    public BatchClient open() {
        return BatchClient.open(new BatchAssembly(
                catalog,
                protocols,
                configuration,
                transport,
                authorities.attempts(),
                authorities.reads(),
                clock,
                configuration.bounds()));
    }
}
