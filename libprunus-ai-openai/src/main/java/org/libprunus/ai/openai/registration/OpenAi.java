package org.libprunus.ai.openai.registration;

import java.util.List;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.openai.responses.ResponsesProtocol;
import org.libprunus.ai.protocol.ProtocolProvider;

public final class OpenAi {
    private OpenAi() {}

    public static ProtocolProvider protocols() {
        return OpenAiProtocols.INSTANCE;
    }

    /** A model, its destination and the streaming route on which fresh generation requests the default service tier. */
    public record DefaultServiceTier(ModelRegistration model, DestinationBinding destination, OperationRoute route) {
        public DefaultServiceTier {
            DestinationBinding.requireDestination(model.endpoint(), destination);
            ResponsesProtocol.requireDefaultTierRoute(model, route);
        }
    }

    /** Requests the default service tier only for fresh generation on the selected streaming route. */
    public static ProtocolProvider protocolsWithDefaultServiceTier(
            ModelRegistration model, DestinationBinding destination, OperationRoute route) {
        return protocolsWithDefaultServiceTier(List.of(new DefaultServiceTier(model, destination, route)));
    }

    /**
     * One provider for every listed model; each model requests the default service tier on its own route. A model
     * must be listed at most once.
     */
    public static ProtocolProvider protocolsWithDefaultServiceTier(List<DefaultServiceTier> selections) {
        return new OpenAiProtocols(selections);
    }
}
