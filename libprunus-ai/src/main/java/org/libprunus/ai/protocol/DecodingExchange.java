package org.libprunus.ai.protocol;

import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class DecodingExchange {

    private final ExchangeId exchange;
    private final OperationRoute route;
    private final DestinationBinding destination;
    private final ReceptionLimits reception;

    DecodingExchange(
            ExchangeId exchange, OperationRoute route, DestinationBinding destination, ReceptionLimits reception) {
        this.exchange = exchange;
        this.route = route;
        this.destination = destination;
        this.reception = reception;
    }

    public ExchangeId exchange() {
        return exchange;
    }

    public OperationRoute route() {
        return route;
    }

    public DestinationBinding destination() {
        return destination;
    }

    public ReceptionLimits reception() {
        return reception;
    }
}
