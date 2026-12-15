package org.libprunus.ai.protocol;

import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.core.annotation.NotApi;

@NotApi
public interface ProtocolTransportFactory {

    default AdapterIdentity artifact() {
        return TransportArtifacts.BY_FACTORY.get(getClass());
    }

    /** Takes ownership of the credential publications and scheduler, including on failed opens. */
    ProtocolTransport open(TransportConfiguration configuration);
}
