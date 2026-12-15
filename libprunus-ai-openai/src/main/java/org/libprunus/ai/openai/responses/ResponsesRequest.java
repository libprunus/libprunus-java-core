package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.bool;
import static org.libprunus.ai.openai.responses.ResponsesJson.field;
import static org.libprunus.ai.openai.responses.ResponsesJson.object;
import static org.libprunus.ai.openai.responses.ResponsesJson.text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.AnswerKind;
import org.libprunus.ai.catalog.MediaKind;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.catalog.ToolCount;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.openai.responses.ResponsesCallProjection.Wire;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.protocol.CompiledBlockProjection;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.ProtocolPlan.ProjectedBlock;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.ai.protocol.SingleCallProjection.Encoding;
import org.libprunus.ai.protocol.SingleCallProjection.NamedTool;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.request.CallRequest;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.request.NamedValue;
import org.libprunus.ai.request.SearchRequest;
import org.libprunus.ai.request.SummarySelection;
import org.libprunus.ai.request.ToolOffer;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.Header;
import org.libprunus.ai.wire.HttpMethod;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonReadResult;
import org.libprunus.json.JsonReader;
import org.libprunus.json.JsonToken;
import org.libprunus.json.JsonTreeGate;
import org.libprunus.json.JsonTreeResult;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

final class ResponsesRequest {
    private static final List<Header> HEADERS = List.of(
            Header.builder().name("content-type").value("application/json").build());

    record Route(ProtocolPlan plan, OperationRoute operation, int maximumBytes) {
        Route {
            var facts = plan.model().routes().get(operation);
            if (facts == null || maximumBytes <= 0) {
                throw new IllegalArgumentException("Unregistered Responses route");
            }
            maximumBytes =
                    Math.toIntExact(Math.min(maximumBytes, facts.transport().encodedRequestBytes()));
        }

        RouteConstraints constraints() {
            return Objects.requireNonNull(plan.model().routes().get(operation));
        }

        Delivery delivery() {
            return operation.delivery();
        }
    }

    record Basis(
            ModelRegistration model,
            OperationRoute operation,
            CompiledBlockProjection projection,
            RouteConstraints constraints,
            int maximumBytes) {

        static Basis forMembers(
                ModelRegistration model,
                OperationRoute operation,
                CompiledBlockProjection projection,
                int maximumBytes) {
            return new Basis(
                    model,
                    operation,
                    projection,
                    Objects.requireNonNull(model.routes().get(operation)),
                    maximumBytes);
        }
    }

    record Prepared(Wire wire, Map<String, FunctionTool> functions, Generation generation, Route route)
            implements Encoding.Encoded {
        Prepared {
            functions = Map.copyOf(functions);
        }

        @Override
        public FrozenRequest request() {
            return wire.request();
        }

        @Override
        public String toString() {
            return "Prepared Responses request";
        }
    }

    private sealed interface Written {
        record Body(Bytes bytes) implements Written {}

        record Refusal(Encoding encoding, String detail) implements Written {}
    }

    private record Call(Generation generation, ModelRegistration model, Delivery delivery, List<NamedTool> named) {}

    private record Options(
            CompiledBlockProjection blocks,
            int bound,
            Optional<ResponsesCacheKey> cacheKey,
            Optional<CallRequest> request) {}

    private static String binding(Basis basis, NamedValue value) {
        return switch (basis.projection().projectBinding(value, basis.maximumBytes())) {
            case BlockEncoding.Written written -> text(written.bytes());
            case BlockEncoding.Problem problem -> throw new IllegalArgumentException("Responses binding " + problem);
        };
    }

    private ResponsesRequest() {}

    static Encoding freeze(
            SingleCallProjection.Input input,
            SingleCallProjection.Budget budget,
            ResponsesBlockProjection blocks,
            ResponsesCallProjection.Policy policy) {
        if (!(input.request().input() instanceof Generation generation)) {
            return new Encoding.Unsupported();
        }
        var projected = input.generation().orElseThrow();
        var selection = input.request().route();
        var model = input.plan().model();
        var route = new Route(
                input.plan(),
                new OperationRoute(Operation.GENERATE, selection.delivery(), selection.processing()),
                budget.maximumBytes());
        var replay = ResponsesHistory.replay(input.history());
        var items = new ArrayList<JsonValue>();
        boolean currentBinding = false;
        int mediaIndex = 0;
        for (var block : projected.blocks()) {
            switch (block) {
                case ProjectedBlock.Text written -> {
                    var content = written.kind() == ProjectedBlock.Kind.INSTRUCTION
                            ? instruction(written.bytes())
                            : Optional.of(text(written.bytes()));
                    if (content.isEmpty()) {
                        return new Encoding.Unsupported();
                    }
                    items.add(message(
                            switch (written.kind()) {
                                case INSTRUCTION, RUN_INSTRUCTIONS -> "developer";
                                case VERSION_CONTEXT, SHARED, TURN -> "user";
                            },
                            content.get()));
                    currentBinding |= written.kind() != ProjectedBlock.Kind.INSTRUCTION
                            && written.kind() != ProjectedBlock.Kind.RUN_INSTRUCTIONS;
                }
                case ProjectedBlock.Media media -> {
                    var kind = Objects.requireNonNull(
                            MediaKind.forMime(media.value().type().mime()));
                    items.add(ResponsesMedia.mediaMessage(
                            kind,
                            mediaIndex++,
                            "data:" + kind.mime() + ";base64,"
                                    + ResponsesMedia.base64(media.value().content())));
                }
            }
        }
        if (!currentBinding && input.history().isEmpty()) {
            items.add(message("user", "{}"));
        }
        int position = items.size() - generation.turn().size();
        items.addAll(position, replay.earlier());
        items.addAll(position + replay.earlier().size(), replay.latest());
        var options = new Options(
                blocks,
                budget.maximumBytes(),
                ResponsesCacheKey.select(budget, route.constraints(), projected.blocks()),
                Optional.of(input.request()));
        var fields = new ResponsesCountInput.Writer(policy.countShape());
        if (!policy.applyDefaultTier(route.operation(), input.request().annotation(), fields)) {
            return new Encoding.Unsupported();
        }
        return switch (body(new Call(generation, model, selection.delivery(), input.tools()), items, options, fields)) {
            case Written.Refusal refusal -> refusal.encoding();
            case Written.Body body -> {
                var functions =
                        HashMap.<String, FunctionTool>newHashMap(input.tools().size());
                input.tools().forEach(named -> functions.put(named.wireName(), named.definition()));
                var headers = new ArrayList<>(HEADERS);
                headers.addAll(input.request().annotation().headers());
                var history = new ResponsesSequence.Replay(
                        input.history(),
                        items.size()
                                - generation.turn().size()
                                - replay.earlier().size()
                                - replay.latest().size(),
                        replay.earlier().size() + replay.latest().size());
                var request = new FrozenRequest(
                        HttpMethod.POST,
                        ResponsesWire.PATH,
                        headers,
                        history.preserve(body.bytes(), budget.maximumBytes()));
                var countInput = fields.freeze(
                        items.size(), !input.request().annotation().fields().isEmpty(), history);
                var wire = new Wire(request, countInput, policy.defaultTierRoute());
                yield new Prepared(wire, functions, generation, route);
            }
        };
    }

    static Encoding count(Prepared prepared) {
        var create = prepared.request();
        return switch (prepared.wire().countInput()) {
            case ResponsesCountInput.Unavailable problem ->
                switch (problem) {
                    case UNVERIFIED -> new Encoding.Unsupported();
                    case TOO_LARGE -> new Encoding.TooLarge();
                };
            case ResponsesCountInput.Local ignored -> encodedCount(create, create.body());
            case ResponsesCountInput.Projected projected ->
                switch (write(projected.fields(), prepared.route().maximumBytes())) {
                    case Written.Refusal refusal -> refusal.encoding();
                    case Written.Body body ->
                        encodedCount(
                                create,
                                projected
                                        .replay()
                                        .preserve(body.bytes(), prepared.route().maximumBytes()));
                };
        };
    }

    private static Encoding.Encoded encodedCount(FrozenRequest create, Bytes body) {
        var request = FrozenRequest.builder(ConstructionBounds.PROFILE)
                .authentication(create.authentication())
                .method(create.method())
                .path(ResponsesWire.COUNT_PATH)
                .headers(create.headers())
                .body(body)
                .build();
        return () -> request;
    }

    static FrozenRequest member(Basis basis, Generation generation) {
        if (generation.history().turnCount() != 0) {
            throw new IllegalArgumentException("Responses history does not match the committed turns");
        }
        var model = basis.model();
        var capabilities = model.toolsAndOutput();
        var answer = switch (generation.format()) {
            case AnswerFormat.Text ignored -> AnswerKind.TEXT;
            case AnswerFormat.JsonText ignored -> AnswerKind.JSON_TEXT;
            case AnswerFormat.JsonObject ignored -> AnswerKind.JSON_OBJECT;
            case AnswerFormat.JsonSchema schema -> {
                if (!capabilities.strictness().contains(schema.strictness())) {
                    throw new IllegalArgumentException("Unsupported answer strictness");
                }
                yield AnswerKind.JSON_SCHEMA;
            }
        };
        if (!capabilities.answers().contains(answer)) {
            throw new IllegalArgumentException("Unsupported Responses answer format");
        }
        var reasoningSupport = model.reasoning();
        if (generation
                        .reasoning()
                        .effort()
                        .map(effort -> !reasoningSupport.efforts().contains(effort))
                        .orElse(!reasoningSupport.mayOmit())
                || generation.reasoning().summary() == SummarySelection.REQUEST && !reasoningSupport.summaries()) {
            throw new IllegalArgumentException("Unsupported Responses reasoning");
        }
        if (generation.tools() instanceof ToolOffer.Offered offered) {
            var count = offered.tools().isEmpty()
                    ? ToolCount.NONE
                    : switch (offered.selection()) {
                        case SINGLE -> ToolCount.SINGLE;
                        case PARALLEL -> ToolCount.PARALLEL;
                    };
            if (!capabilities.tools().contains(count)) {
                throw new IllegalArgumentException("Unsupported function selection");
            }
            if (!offered.tools().isEmpty()) {
                throw new IllegalArgumentException("Batch members offer no tools");
            }
        } else if (!(generation.search() instanceof SearchRequest.Off)) {
            throw new IllegalArgumentException("Answer-only generation cannot search");
        }
        var input = new ArrayList<JsonValue>();
        input.add(message("developer", generation.instruction().text()));
        generation.versionContext().forEach(value -> input.add(message("user", binding(basis, value))));
        ResponsesMedia.media(basis, generation.media(), input);
        generation.runInstructions().ifPresent(run -> input.add(message("developer", text(run.utf8()))));
        generation.shared().forEach(value -> input.add(message("user", binding(basis, value))));
        generation.turn().forEach(value -> input.add(message("user", binding(basis, value))));
        if (generation.versionContext().isEmpty()
                && generation.shared().isEmpty()
                && generation.turn().isEmpty()) {
            input.add(message("user", "{}"));
        }
        var options = new Options(basis.projection(), basis.maximumBytes(), Optional.empty(), Optional.empty());
        var fields = new ResponsesCountInput.Writer(ResponsesCountInput.Shape.UNCHANGED);
        return switch (body(
                new Call(generation, model, basis.operation().delivery(), List.of()), input, options, fields)) {
            case Written.Refusal refusal -> throw new IllegalArgumentException(refusal.detail());
            case Written.Body body -> frozen(body.bytes());
        };
    }

    private static FrozenRequest frozen(Bytes body) {
        return new FrozenRequest(HttpMethod.POST, ResponsesWire.PATH, HEADERS, body);
    }

    private static Written body(Call call, List<JsonValue> items, Options options, ResponsesCountInput.Writer fields) {
        var generation = call.generation();
        var model = call.model();
        var capabilities = model.toolsAndOutput();
        int bound = options.bound();
        var cacheKey = options.cacheKey().orElse(null);
        fields.shared(field("model", model.remoteModel()));
        fields.createOnly(new JsonMember(
                "max_output_tokens", new JsonNumber(Integer.toString(generation.maximumOutputTokens()))));
        fields.shared(field("truncation", "disabled"));
        switch (call.delivery()) {
            case SINGLE, BATCH -> {}
            case STREAM -> fields.createOnly(new JsonMember("stream", bool(true)));
        }
        options.request().ifPresent(request -> {
            request.storeResponse().ifPresent(value -> fields.createOnly(new JsonMember("store", bool(value))));
            request.annotation()
                    .fields()
                    .forEach(value -> fields.createOnly(new JsonMember(value.name(), value.value())));
            if (request.automaticCache() == CallRequest.AutomaticCache.IMPLICIT) {
                fields.createOnly(
                        new JsonMember("prompt_cache_options", object(field("mode", "implicit"), field("ttl", "30m"))));
            }
        });

        JsonObject format;
        switch (generation.format()) {
            case AnswerFormat.Text ignored -> format = object(field("type", "text"));
            case AnswerFormat.JsonObject ignored -> format = object(field("type", "json_object"));
            case AnswerFormat.JsonText formatText -> {
                var refusal = refusal(
                        ResponsesSchema.check(formatText.schema(), Strictness.RELAXED, bound, capabilities.schema()));
                if (refusal != null) {
                    return refusal;
                }
                switch (write(formatText.schema(), bound)) {
                    case Written.Refusal failed -> {
                        return failed;
                    }
                    case Written.Body schema -> {
                        items.add(1, message("developer", text(schema.bytes())));
                        if (cacheKey != null) {
                            cacheKey.schema(schema.bytes());
                        }
                    }
                }
                format = object(field("type", "text"));
            }
            case AnswerFormat.JsonSchema schema -> {
                var refusal = refusal(
                        ResponsesSchema.check(schema.schema(), schema.strictness(), bound, capabilities.schema()));
                if (refusal != null) {
                    return refusal;
                }
                if (cacheKey != null) {
                    switch (write(schema.schema(), bound)) {
                        case Written.Refusal failed -> {
                            return failed;
                        }
                        case Written.Body canonical -> cacheKey.schema(canonical.bytes());
                    }
                }
                format = object(
                        field("type", "json_schema"),
                        field("name", "answer"),
                        new JsonMember("schema", schema.schema()),
                        new JsonMember(
                                "strict",
                                switch (schema.strictness()) {
                                    case STRICT -> bool(true);
                                    case RELAXED -> bool(false);
                                }));
            }
        }
        fields.shared(new JsonMember("text", object(new JsonMember("format", format))));
        fields.shared(new JsonMember("input", new JsonArray(items)));
        var reasoning = new ArrayList<JsonMember>();
        generation.reasoning().effort().ifPresent(effort -> reasoning.add(field("effort", effort.spelling())));
        switch (generation.reasoning().summary()) {
            case OMIT -> {}
            case REQUEST -> reasoning.add(field("summary", "auto"));
        }
        if (!reasoning.isEmpty()) {
            fields.shared(new JsonMember("reasoning", new JsonObject(reasoning)));
        }

        var tools = new ArrayList<JsonValue>();
        if (generation.tools() instanceof ToolOffer.Offered offered) {
            for (var named : call.named()) {
                var block = options.blocks().projectTool(named.wireName(), named.definition());
                var refusal =
                        refusal(ResponsesSchema.checkTool(named.definition(), block, bound, capabilities.schema()));
                if (refusal != null) {
                    return refusal;
                }
                tools.add(ResponsesBlockProjection.function(block));
                if (cacheKey != null) {
                    cacheKey.tool(block, bound);
                }
            }
            if (!call.named().isEmpty()) {
                fields.shared(new JsonMember(
                        "parallel_tool_calls",
                        switch (offered.selection()) {
                            case SINGLE -> bool(false);
                            case PARALLEL -> bool(true);
                        }));
            }
            var budget = options.request().map(CallRequest::remainingSearches).orElseGet(java.util.OptionalInt::empty);
            ResponsesSearch.append(generation.search(), tools, fields, budget);
        }
        if (call.delivery() != Delivery.BATCH && !model.reasoning().efforts().isEmpty()) {
            fields.includeReasoning();
        }
        if (!tools.isEmpty()) {
            fields.shared(new JsonMember("tools", new JsonArray(tools)));
        }
        if (cacheKey != null) {
            fields.createOnly(field("prompt_cache_key", cacheKey.optimizationKey()));
        }
        return write(fields.create(), bound);
    }

    private static Written.@Nullable Refusal refusal(ResponsesSchema.Support support) {
        return switch (support) {
            case SUPPORTED -> null;
            case TOO_LARGE -> new Written.Refusal(new Encoding.TooLarge(), "Invalid Responses JSON");
            case UNSUPPORTED -> new Written.Refusal(new Encoding.Unsupported(), "Unsupported Responses schema");
        };
    }

    private static Optional<String> instruction(Bytes encoded) {
        var reader = JsonReader.open(encoded, new JsonLimits(encoded.size(), new JsonLimits().maxContainerDepth()));
        var cursor = reader.cursor();
        if (cursor.next() && cursor.token() == JsonToken.STRING) {
            var value = cursor.text();
            if (!cursor.next() && reader.finish() instanceof JsonReadResult.Accepted) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }

    private static Written write(JsonValue value, int bound) {
        if (JsonTreeGate.check(value, new JsonLimits(bound, new JsonLimits().maxContainerDepth()), List.of())
                instanceof JsonTreeResult.Rejected rejected) {
            return new Written.Refusal(
                    rejected.kind() == JsonTreeResult.Kind.TEXT_LENGTH
                            ? new Encoding.TooLarge()
                            : new Encoding.Unsupported(),
                    "Invalid Responses JSON");
        }
        return switch (JsonWriter.canonical(value, bound, JsonOutput.bytes(bound))) {
            case JsonWriteResult.Written written -> new Written.Body(written.utf8());
            case JsonWriteResult.Rejected rejected ->
                new Written.Refusal(
                        switch (rejected.kind()) {
                            case TEXT_LENGTH, BYTE_LIMIT -> new Encoding.TooLarge();
                            case NUMBER_OUT_OF_RANGE -> new Encoding.Unsupported();
                        },
                        "Responses JSON exceeds the encoding budget");
            case JsonWriteResult.Digested ignored ->
                new Written.Refusal(new Encoding.Unsupported(), "Responses JSON exceeds the encoding budget");
        };
    }

    static JsonObject message(String role, String text) {
        return object(
                field("role", role),
                new JsonMember(
                        "content", new JsonArray(List.of(object(field("type", "input_text"), field("text", text))))));
    }
}
