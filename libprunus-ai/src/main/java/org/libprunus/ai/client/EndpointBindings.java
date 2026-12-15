package org.libprunus.ai.client;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SSLContext;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.CredentialSourceId;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.protocol.ProtocolProvider.ConfigurationRefusal;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.ai.routing.SlotRegistration;
import org.libprunus.core.credential.CredentialSource;

record EndpointBindings(
        ConstructionBounds bounds,
        ClientModels models,
        Map<EndpointId, EndpointRegistration> endpoints,
        Map<CredentialSourceId, CredentialSource> sources,
        Map<EndpointId, SSLContext> tlsContexts,
        Map<EndpointId, SlotRegistration> slotRegistrations) {
    List<TransportConfiguration.Endpoint> bind() {
        var result = new ArrayList<TransportConfiguration.Endpoint>();
        for (var endpoint : endpoints.values()) {
            var reception = new LinkedHashSet<ReceptionLimits>();
            var id = endpoint.destination().endpoint();
            for (var model : models.registrations()) {
                if (id.equals(model.endpoint())) {
                    model.routes()
                            .values()
                            .forEach(limits -> reception.add(limits.transport().reception()));
                }
            }
            var configured = TransportConfiguration.Endpoint.builder(bounds)
                    .registration(endpoint)
                    .receptionProfiles(List.copyOf(reception));
            if (endpoint.authentication().requiresCredential()) {
                var source = sources.get(endpoint.credentialSource().orElseThrow());
                if (source == null) {
                    throw new ConfigurationRefusal(ConfigurationRefusal.Reason.CREDENTIAL_SOURCE);
                }
                configured.credentials(source);
            }
            var tlsContext = tlsContexts.get(id);
            if (tlsContext != null) {
                configured.tlsContext(tlsContext);
            }
            var slotRegistration = slotRegistrations.get(id);
            if (slotRegistration != null) {
                configured.slotRegistration(slotRegistration);
            }
            result.add(configured.build());
        }
        return result;
    }
}
