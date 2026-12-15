package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.libprunus.ai.cache.encoding.ModelDescriptionSemantics;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.ModelCatalog;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.ModelKey;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.ProtocolCompiler;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.ProtocolProvider;
import org.libprunus.ai.protocol.ProtocolRegistration;
import org.libprunus.ai.protocol.PublishedProtocolProvider;
import org.libprunus.ai.protocol.VerifiedDirectRoute;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.core.bytes.Bytes;

final class ClientModels {
    private final ConstructionBounds bounds;
    private final Map<ModelIdentity, ModelRegistration> models = new LinkedHashMap<>();
    private final Map<ModelKey, ModelIdentity> current = new HashMap<>();
    private final List<ProtocolProvider> providers = new ArrayList<>();
    private final Map<ProtocolId, AdapterIdentity> artifacts = new HashMap<>();

    ClientModels(ConstructionBounds bounds) {
        this.bounds = bounds;
    }

    void model(ModelRegistration value) {
        var identity = require(value, "model", DEFAULT).identity();
        if (current.containsKey(identity.key())) {
            DEFAULT.logRefusal(RefusalRule.DUPLICATE, "model key");
            throw new ProtocolProvider.ConfigurationRefusal(
                    ProtocolProvider.ConfigurationRefusal.Reason.DUPLICATE_MODEL);
        }
        pinnedModel(value);
        current.put(identity.key(), identity);
    }

    void pinnedModel(ModelRegistration value) {
        var identity = require(value, "model", DEFAULT).identity();
        checkCount(models.size() + 1, "model identity");
        if (models.putIfAbsent(identity, value) != null) {
            DEFAULT.logRefusal(RefusalRule.DUPLICATE, "model identity");
            throw new ProtocolProvider.ConfigurationRefusal(
                    ProtocolProvider.ConfigurationRefusal.Reason.DUPLICATE_REVISION);
        }
    }

    void protocol(ProtocolProvider provider) {
        if (!(require(provider, "protocol provider", DEFAULT) instanceof PublishedProtocolProvider published)) {
            throw DEFAULT.invalid(
                    RefusalRule.NOT_CONFIGURED, "protocol artifact", "Protocol artifact identity is required");
        }
        var artifact = require(published.artifact(), "protocol artifact", DEFAULT);
        checkCount(providers.size() + 1, "protocol providers");
        List<ProtocolId> protocols = require(provider.protocols(), "protocol identifiers", DEFAULT);
        checkCount(Math.addExact(artifacts.size(), protocols.size()), "protocol identifiers");
        var unique = Set.copyOf(protocols);
        if (unique.isEmpty()
                || unique.size() != protocols.size()
                || !Collections.disjoint(unique, artifacts.keySet())) {
            throw DEFAULT.invalid(RefusalRule.REGISTRATION, "protocol identifiers", "Protocol registration is invalid");
        }
        unique.forEach(id -> artifacts.put(id, artifact));
        providers.add(provider);
    }

    Collection<ModelRegistration> registrations() {
        return models.values();
    }

    Compiled compile(
            Map<EndpointId, EndpointRegistration> endpoints, Optional<VerifiedDirectRoute.Deployment> directRoutes) {
        DEFAULT.requireNonempty(!models.isEmpty(), "models");
        var registrations = models.values().stream()
                .map(model -> {
                    if (!endpoints.containsKey(model.endpoint())) {
                        throw new ProtocolProvider.ConfigurationRefusal(
                                ProtocolProvider.ConfigurationRefusal.Reason.ENDPOINT);
                    }
                    var registration = ProtocolRegistration.builder(bounds)
                            .model(model)
                            .endpoint(require(endpoints.get(model.endpoint()), "model endpoint", DEFAULT));
                    directRoutes.ifPresent(registration::directRoutes);
                    return registration.build();
                })
                .toList();
        var compiled = ProtocolCompiler.compile(providers, registrations, bounds);
        var entries = new ArrayList<ModelCatalog.Entry>();
        var plans = new HashMap<ModelIdentity, ProtocolPlan>();
        for (var plan : compiled.plans()) {
            var model = plan.model();
            if (!plan.adapter().equals(artifacts.get(model.protocol()))
                    || !plan.adapter().version().equals(ClientArtifacts.TRANSPORT.version())) {
                throw DEFAULT.invalid(
                        RefusalRule.BINDING, "protocol artifact", "Compiled protocol artifact does not match");
            }
            var endpoint = require(endpoints.get(model.endpoint()), "model endpoint", DEFAULT);
            var digest = ModelDescriptionSemantics.digest(model, endpoint, compiled.namingLimits(), Bytes.MAXIMUM_SIZE);
            entries.add(ModelCatalog.Entry.compiled(
                    model, endpoint.destination(), plan.adapter(), digest, plan::resources));
            plans.put(model.identity(), plan);
        }
        return new Compiled(compiled, entries, plans);
    }

    ModelCatalog catalog(Compiled compiled) {
        return ModelCatalog.assemble(
                current, compiled.entries(), bounds, compiled.protocols().namingLimits());
    }

    private void checkCount(int count, String subject) {
        ConstructionBounds.requireItemCount(count, subject, bounds.items(), ConstructionBounds.ITEM_COUNT);
    }

    record Compiled(
            ProtocolCompiler.CompiledProtocols protocols,
            List<ModelCatalog.Entry> entries,
            Map<ModelIdentity, ProtocolPlan> plans) {}
}
