package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.field;
import static org.libprunus.ai.openai.responses.ResponsesJson.member;

import java.util.ArrayList;
import java.util.Optional;
import org.libprunus.ai.cache.CacheBlockBytes.ToolBlock;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.ServiceTier;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.protocol.InputTokenCounting;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.request.NamedValue;
import org.libprunus.ai.request.RequestAnnotation;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.JsonRecordReader.ProjectionFailure;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonReadResult;
import org.libprunus.json.JsonReader;
import org.libprunus.json.JsonValue;

final class ResponsesCallProjection implements SingleCallProjection, InputTokenCounting, ResponsesTurnRecovery {
    record Wire(FrozenRequest request, ResponsesCountInput countInput, Optional<OperationRoute> defaultTierRoute) {
        @Override
        public String toString() {
            return "Responses wire";
        }
    }

    record Policy(ResponsesCountInput.Shape countShape, Optional<OperationRoute> defaultTierRoute) {
        boolean applyDefaultTier(
                OperationRoute route, RequestAnnotation annotation, ResponsesCountInput.Writer fields) {
            if (defaultTierRoute.isEmpty()) {
                return true;
            }
            if (!defaultTierRoute.get().equals(route)) {
                return false;
            }
            for (var member : annotation.fields()) {
                if (ServiceTier.FIELD.equals(member.name())) {
                    return false;
                }
            }
            fields.createOnly(field(ServiceTier.FIELD, ServiceTier.DEFAULT.spelling()));
            return true;
        }
    }

    private final ResponsesBlockProjection blocks;
    private final Policy policy;

    ResponsesCallProjection(ResponsesBlockProjection blocks, Policy policy) {
        this.policy = policy;
        this.blocks = blocks;
    }

    @Override
    public BlockEncoding projectBinding(NamedValue value, int maximumBytes) {
        return blocks.projectBinding(value, maximumBytes);
    }

    @Override
    public ToolBlock projectTool(String providerName, FunctionTool tool) {
        return blocks.projectTool(providerName, tool);
    }

    @Override
    public Encoding encode(Input input, Budget budget) {
        return ResponsesRequest.freeze(input, budget, blocks, policy);
    }

    @Override
    public Encoding reopen(Input input, Budget budget, FrozenRequest request) {
        var selection = input.request().route();
        var route = new ResponsesRequest.Route(
                input.plan(),
                new OperationRoute(
                        org.libprunus.ai.identity.Operation.GENERATE, selection.delivery(), selection.processing()),
                budget.maximumBytes());
        if (!request.path().equals(ResponsesWire.PATH)
                || request.method() != org.libprunus.ai.wire.HttpMethod.POST
                || !(input.request().input() instanceof Generation generation)
                || !matchesTools(input, generation, request, route.maximumBytes())) {
            return new Encoding.Unsupported();
        }
        var functions = input.tools().stream()
                .collect(java.util.stream.Collectors.toMap(NamedTool::wireName, NamedTool::definition));
        var wire = new Wire(request, policy.countShape().reopened(), Optional.empty());
        return new ResponsesRequest.Prepared(wire, functions, generation, route);
    }

    private boolean matchesTools(Input input, Generation generation, FrozenRequest request, int budget) {
        if (request.body().size() > budget) return false;
        var reader = JsonReader.open(request.body(), new JsonLimits(budget, new JsonLimits().maxContainerDepth()));
        JsonValue body;
        try {
            body = ResponsesRecord.data(reader.cursor());
        } catch (ProjectionFailure malformed) {
            return false;
        }
        if (!(reader.finish() instanceof JsonReadResult.Accepted) || !(body instanceof JsonObject)) return false;
        var actual = member(body, "tools");
        var expected = new ArrayList<JsonValue>();
        var supported = input.plan().model().toolsAndOutput().schema();
        for (var named : input.tools()) {
            var block = blocks.projectTool(named.wireName(), named.definition());
            if (ResponsesSchema.checkTool(named.definition(), block, budget, supported)
                    != ResponsesSchema.Support.SUPPORTED) return false;
            expected.add(ResponsesBlockProjection.function(block));
        }
        ResponsesSearch.append(
                generation.search(),
                expected,
                new ResponsesCountInput.Writer(policy.countShape()),
                input.request().remainingSearches());
        if (expected.isEmpty()) return actual == null;
        return actual instanceof JsonArray tools
                && tools.elements().size() == expected.size()
                && ResponsesJson.encode(tools, budget).equals(ResponsesJson.encode(new JsonArray(expected), budget));
    }

    @Override
    public Encoding projectCount(Encoding.Encoded generation) {
        if (!(generation instanceof ResponsesRequest.Prepared prepared)
                || prepared.route().plan().projection(prepared.route().operation()) != this) {
            return new Encoding.Unsupported();
        }
        return ResponsesRequest.count(prepared);
    }

    @Override
    public Reader openCountReader(ReceptionLimits limits) {
        return new ResponsesInputTokenCountReader(limits);
    }
}
