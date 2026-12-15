package org.libprunus.ai.protocol;

import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.core.annotation.NotApi;

public interface PublishedProtocolProvider extends ProtocolProvider {

    /** Identity read from the provider artifact, independently of the compiled route. */
    @NotApi
    AdapterIdentity artifact();
}
