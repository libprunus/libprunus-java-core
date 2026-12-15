package org.libprunus.ai.openai.registration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.openai.batches.FileBatchProtocol;
import org.libprunus.ai.openai.reranking.RerankingProtocol;
import org.libprunus.ai.openai.responses.ResponsesProtocol;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.ProtocolProvider;
import org.libprunus.ai.protocol.ProtocolRegistration;
import org.libprunus.ai.protocol.PublishedProtocolProvider;

final class OpenAiProtocols implements PublishedProtocolProvider {
    static final OpenAiProtocols INSTANCE = new OpenAiProtocols();

    @FunctionalInterface
    private interface Compiler {
        ProtocolPlan compile(ProtocolRegistration registration, Optional<OperationRoute> defaultTierRoute);
    }

    private final Map<ModelIdentity, OpenAi.DefaultServiceTier> selections;
    private final AdapterIdentity artifact;
    private final List<ProtocolId> protocols;
    private final Map<ProtocolId, Compiler> compilers;

    private OpenAiProtocols() {
        selections = Map.of();
        var responses = ResponsesProtocol.provider();
        artifact = responses.artifact();
        var reranking = new RerankingProtocol(artifact, ResponsesProtocol.TOOL_NAME_LIMIT);
        var entries = new LinkedHashMap<ProtocolId, Compiler>();
        register(
                entries,
                responses,
                (registration, route) -> route.isEmpty()
                        ? responses.compile(registration, FileBatchProtocol::new)
                        : responses.compile(registration, FileBatchProtocol::new, route));
        register(entries, reranking, (registration, ignored) -> reranking.compile(registration));
        protocols = List.copyOf(entries.keySet());
        compilers = Map.copyOf(entries);
    }

    OpenAiProtocols(List<OpenAi.DefaultServiceTier> tiers) {
        var bound = new LinkedHashMap<ModelIdentity, OpenAi.DefaultServiceTier>();
        for (var tier : tiers) {
            if (bound.putIfAbsent(tier.model().identity(), tier) != null) {
                throw new IllegalArgumentException("Duplicate Responses service tier model");
            }
        }
        selections = Map.copyOf(bound);
        artifact = INSTANCE.artifact;
        protocols = INSTANCE.protocols;
        compilers = INSTANCE.compilers;
    }

    @Override
    public AdapterIdentity artifact() {
        return artifact;
    }

    @Override
    public List<ProtocolId> protocols() {
        return protocols;
    }

    @Override
    public ProtocolPlan compile(ProtocolRegistration registration) {
        var compiler = compilers.get(registration.model().protocol());
        if (compiler == null) {
            throw new IllegalArgumentException("Unsupported OpenAI protocol identifier");
        }
        return compiler.compile(registration, routeFor(registration));
    }

    private Optional<OperationRoute> routeFor(ProtocolRegistration registration) {
        var tier = selections.get(registration.model().identity());
        if (tier == null) {
            return Optional.empty();
        }
        if (!tier.model().equals(registration.model())
                || !tier.destination().equals(registration.endpoint().destination())) {
            throw new IllegalArgumentException("Inconsistent Responses service tier registration");
        }
        return Optional.of(tier.route());
    }

    private static void register(Map<ProtocolId, Compiler> entries, ProtocolProvider provider, Compiler compiler) {
        for (var id : provider.protocols()) {
            if (entries.putIfAbsent(id, compiler) != null) {
                throw new IllegalStateException("Duplicate OpenAI protocol identifier");
            }
        }
    }
}
