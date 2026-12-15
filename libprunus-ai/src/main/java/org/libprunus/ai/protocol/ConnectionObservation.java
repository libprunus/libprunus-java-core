package org.libprunus.ai.protocol;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Optional;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.core.annotation.NotApi;

@NotApi
public interface ConnectionObservation {

    ExchangeId exchange();

    DestinationBinding destination();

    ConnectionIdentity connection();

    ResolutionObservation resolution();

    @NotApi
    interface ConnectionIdentity {}

    @NotApi
    interface ResolutionObservation {

        InetSocketAddress peer();

        Optional<InetAddress> resolvedAddress();

        Optional<InetSocketAddress> proxyTarget();
    }
}
