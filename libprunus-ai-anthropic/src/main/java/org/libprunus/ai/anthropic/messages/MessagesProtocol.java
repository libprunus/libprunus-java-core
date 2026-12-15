package org.libprunus.ai.anthropic.messages;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.libprunus.ai.cache.CacheBlockBytes;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.AdapterName;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.catalog.ToolNames;
import org.libprunus.ai.client.ModelClient;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.protocol.InputTokenCounting;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.ProtocolRegistration;
import org.libprunus.ai.protocol.PublishedProtocolProvider;
import org.libprunus.ai.protocol.RouteSupport;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.ai.protocol.TurnRecovery;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.NamedValue;
import org.libprunus.ai.schema.ToolSchemaProjection;
import org.libprunus.ai.search.SearchMode;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonObject;

public final class MessagesProtocol
        implements PublishedProtocolProvider, SingleCallProjection, InputTokenCounting, TurnRecovery {
    private static final ProtocolId PROTOCOL = new ProtocolId("anthropic-messages");
    private static final int TOOL_NAME_LIMIT = 128;

    public MessagesProtocol() {}

    @Override
    public List<ProtocolId> protocols() {
        return List.of(PROTOCOL);
    }

    @Override
    public AdapterIdentity artifact() {
        return new AdapterIdentity(new AdapterName("libprunus-ai-anthropic"), ModelClient.artifactVersion());
    }

    @Override
    public ProtocolPlan compile(ProtocolRegistration registration) {
        registration.requireProtocolField("Content-Type");
        registration.requireProtocolField("anthropic-version");
        var model = registration.model();
        var plan = ProtocolPlan.builder(registration, artifact())
                .toolNameLimit(TOOL_NAME_LIMIT)
                .batchOperations(Set.of());
        var modes = model.search().domains().keySet();
        if (!model.protocol().equals(PROTOCOL) || modes.contains(SearchMode.OFFLINE)) {
            throw new ConfigurationRefusal(ConfigurationRefusal.Reason.PROTOCOL);
        }
        model.routes().forEach((route, facts) -> {
            if (route.operation() != Operation.GENERATE || route.delivery() == Delivery.BATCH) {
                throw new ConfigurationRefusal(ConfigurationRefusal.Reason.PROTOCOL);
            }
            var support = RouteSupport.builder()
                    .encodableSearchModes(modes)
                    .forcedSearchModes(model.search().canForceSearch() ? Set.of(SearchMode.NETWORK) : Set.of())
                    .cache(facts.cache())
                    .build();
            plan.routeSupport(route, support).projection(route, this).decoder(route, MessagesDecoder::new);
        });
        return plan.build();
    }

    @Override
    public BlockEncoding projectBinding(NamedValue value, int maximumBytes) {
        return BlockEncoding.from(CacheBlockBytes.writeBinding(value, maximumBytes));
    }

    @Override
    public CacheBlockBytes.ToolBlock projectTool(String providerName, FunctionTool tool) {
        ToolNames.requireProjected(providerName, TOOL_NAME_LIMIT);
        var projection = ToolSchemaProjection.project(
                tool.inputSchema(),
                tool.strictness(),
                Set.of("maxItems", "pattern", "format", "maxLength", "minLength", "maximum", "minimum"));
        return CacheBlockBytes.ToolBlock.builder(ConstructionBounds.PROFILE)
                .name(providerName)
                .description(tool.description())
                .inputSchema(projection.schema())
                .strictness(projection.strictness())
                .hints(new JsonObject(List.of()))
                .build();
    }

    @Override
    public Encoding encode(Input input, Budget budget) {
        return MessagesRequest.freeze(input, budget, this);
    }

    @Override
    public Encoding reopen(Input input, Budget budget, FrozenRequest request) {
        return MessagesRequest.reopen(input, budget, request);
    }

    @Override
    public Optional<Bytes> complete(Bytes prefix, List<TurnRecovery.Result> ordered, int maximumBytes) {
        return MessagesHistory.complete(
                prefix, ordered.stream().map(TurnRecovery.Result::result).toList(), maximumBytes);
    }

    @Override
    public Encoding projectCount(Encoding.Encoded generation) {
        var count = MessagesRequest.count(generation.request());
        return (Encoding.Encoded) () -> count;
    }

    @Override
    public Reader openCountReader(ReceptionLimits limits) {
        return new MessagesCountReader(limits);
    }
}
