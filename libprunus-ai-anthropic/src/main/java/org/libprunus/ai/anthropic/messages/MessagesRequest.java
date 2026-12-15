package org.libprunus.ai.anthropic.messages;

import static org.libprunus.ai.anthropic.messages.MessagesJson.encode;
import static org.libprunus.ai.anthropic.messages.MessagesJson.field;
import static org.libprunus.ai.anthropic.messages.MessagesJson.object;
import static org.libprunus.ai.anthropic.messages.MessagesJson.parse;
import static org.libprunus.ai.anthropic.messages.MessagesJson.text;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.libprunus.ai.catalog.MediaKind;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.protocol.ProtocolPlan.ProjectedBlock;
import org.libprunus.ai.protocol.SingleCallProjection.Budget;
import org.libprunus.ai.protocol.SingleCallProjection.Encoding;
import org.libprunus.ai.protocol.SingleCallProjection.Input;
import org.libprunus.ai.reasoning.ReasoningEffort;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.request.CallRequest;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.request.InlineMedia;
import org.libprunus.ai.request.SearchRequest;
import org.libprunus.ai.request.ToolOffer;
import org.libprunus.ai.request.ToolSelectionMode;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.ai.search.SearchDomains;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.Header;
import org.libprunus.ai.wire.HttpMethod;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

final class MessagesRequest {
    private static final String PATH = "/v1/messages";
    private static final Set<String> COUNT_FIELDS =
            Set.of("model", "system", "messages", "tools", "tool_choice", "thinking", "output_config");

    private MessagesRequest() {}

    record Prepared(FrozenRequest request, Input input, int maximumBytes) implements Encoding.Encoded {}

    static Encoding freeze(Input input, Budget budget, MessagesProtocol protocol) {
        if (!(input.request().input() instanceof Generation generation)
                || input.generation().isEmpty()) {
            return new Encoding.Unsupported();
        }
        if (forced(generation.search()) && input.request().remainingSearches().orElse(1) == 0
                || generation.search() instanceof SearchRequest.Available available
                        && available.modes().size() != 1) {
            return new Encoding.Unsupported();
        }
        try {
            var body = new ArrayList<JsonMember>();
            body.add(field("model", input.plan().model().remoteModel()));
            body.add(new JsonMember("max_tokens", new JsonNumber(Integer.toString(generation.maximumOutputTokens()))));
            if (input.request().route().delivery() == Delivery.STREAM) {
                body.add(new JsonMember("stream", JsonBoolean.TRUE));
            }
            if (input.request().automaticCache() == CallRequest.AutomaticCache.EPHEMERAL) {
                body.add(new JsonMember("cache_control", object(field("type", "ephemeral"))));
            }
            content(body, input, budget.maximumBytes());
            tools(body, input, generation, protocol);
            options(body, generation);
            for (var extra : input.request().annotation().fields()) {
                body.add(new JsonMember(extra.name(), extra.value()));
            }
            var headers = new ArrayList<Header>();
            headers.add(Header.builder()
                    .name("Content-Type")
                    .value("application/json")
                    .build());
            headers.add(Header.builder()
                    .name("anthropic-version")
                    .value("2023-06-01")
                    .build());
            headers.addAll(input.request().annotation().headers());
            var wire = request(PATH, headers, encode(new JsonObject(body), budget.maximumBytes()));
            return new Prepared(wire, input, budget.maximumBytes());
        } catch (IllegalArgumentException rejected) {
            return new Encoding.TooLarge();
        }
    }

    private static FrozenRequest request(String path, List<Header> headers, Bytes body) {
        return FrozenRequest.builder(ConstructionBounds.PROFILE)
                .method(HttpMethod.POST)
                .authentication(FrozenRequest.Authentication.API_KEY)
                .path(path)
                .headers(headers)
                .body(body)
                .build();
    }

    static Encoding reopen(Input input, Budget budget, FrozenRequest wire) {
        if (wire.method() != HttpMethod.POST
                || !wire.path().equals(PATH)
                || wire.authentication() != FrozenRequest.Authentication.API_KEY
                || input.generation().isEmpty()) {
            return new Encoding.Unsupported();
        }
        return new Prepared(wire, input, budget.maximumBytes());
    }

    static FrozenRequest count(FrozenRequest original) {
        var root = (JsonObject) parse(original.body());
        var fields = root.members().stream()
                .filter(member -> COUNT_FIELDS.contains(member.name()))
                .toList();
        return request(
                PATH + "/count_tokens",
                original.headers(),
                encode(new JsonObject(fields), original.body().size()));
    }

    private static void content(List<JsonMember> body, Input input, int limit) {
        var system = new ArrayList<JsonValue>();
        var messages = new ArrayList<JsonValue>();
        var current = new ArrayList<JsonValue>();
        for (var block : input.generation().orElseThrow().blocks()) {
            switch (block) {
                case ProjectedBlock.Text item -> {
                    var value = object(field("type", "text"), field("text", text(item.bytes())));
                    switch (item.kind()) {
                        case INSTRUCTION, VERSION_CONTEXT, RUN_INSTRUCTIONS, SHARED -> system.add(value);
                        case TURN -> current.add(value);
                    }
                }
                case ProjectedBlock.Media media -> current.add(media(media.value(), limit));
            }
        }
        for (var previous : input.history()) {
            messages.addAll(MessagesHistory.replay(previous));
        }
        if (!current.isEmpty() || messages.isEmpty()) {
            if (current.isEmpty()) {
                current.add(object(field("type", "text"), field("text", "{}")));
            }
            messages.add(object(field("role", "user"), new JsonMember("content", new JsonArray(current))));
        }
        for (var pending : input.request().pending()) {
            messages.add(object(field("role", "assistant"), new JsonMember("content", new JsonArray(pending))));
        }
        body.add(new JsonMember("system", new JsonArray(system)));
        body.add(new JsonMember("messages", new JsonArray(messages)));
    }

    private static JsonObject media(InlineMedia media, int limit) {
        if (4L * ((media.content().size() + 2L) / 3) > limit) {
            throw new IllegalArgumentException("Media exceeds the request budget");
        }
        String mime = media.type().mime();
        String type = switch (MediaKind.forMime(mime)) {
            case JPEG, PNG -> "image";
            case PDF -> "document";
            case null -> throw new IllegalArgumentException("Unsupported media");
        };
        var encoded = Base64.getEncoder().encode(media.content().asReadOnlyBuffer());
        return object(
                field("type", type),
                new JsonMember(
                        "source",
                        object(
                                field("type", "base64"),
                                field("media_type", mime),
                                field(
                                        "data",
                                        StandardCharsets.US_ASCII
                                                .decode(encoded)
                                                .toString()))));
    }

    private static void tools(List<JsonMember> body, Input input, Generation generation, MessagesProtocol protocol) {
        var tools = new ArrayList<JsonValue>();
        for (var named : input.tools()) {
            var block = protocol.projectTool(named.wireName(), named.definition());
            tools.add(object(
                    field("name", block.name()),
                    field("description", block.description()),
                    new JsonMember("input_schema", block.inputSchema()),
                    new JsonMember(
                            "strict", block.strictness() == Strictness.STRICT ? JsonBoolean.TRUE : JsonBoolean.FALSE)));
        }
        var choice = new ArrayList<JsonMember>();
        var domains = switch (generation.search()) {
            case SearchRequest.Off ignored -> null;
            case SearchRequest.OnDemand request -> request.domains();
            case SearchRequest.Forced request -> request.domains();
            case SearchRequest.Available request ->
                request.modes().values().iterator().next();
        };
        var remaining = input.request().remainingSearches();
        if (domains != null && remaining.orElse(1) > 0) {
            var search = new ArrayList<JsonMember>();
            search.add(field("type", "web_search_20260318"));
            search.add(field("name", "web_search"));
            remaining.ifPresent(
                    value -> search.add(new JsonMember("max_uses", new JsonNumber(Integer.toString(value)))));
            if (domains instanceof SearchDomains.Named named) {
                var allowed = named.domains().stream()
                        .<JsonValue>map(domain -> new JsonString(domain.ascii()))
                        .toList();
                search.add(new JsonMember("allowed_domains", new JsonArray(allowed)));
            }
            tools.add(new JsonObject(search));
            if (forced(generation.search())) {
                choice.add(field("type", "tool"));
                choice.add(field("name", "web_search"));
            }
        }
        if (generation.tools() instanceof ToolOffer.Offered offer && offer.selection() == ToolSelectionMode.SINGLE) {
            if (choice.isEmpty()) {
                choice.add(field("type", "auto"));
            }
            choice.add(new JsonMember("disable_parallel_tool_use", JsonBoolean.TRUE));
        }
        if (!tools.isEmpty()) {
            body.add(new JsonMember("tools", new JsonArray(tools)));
        }
        if (!choice.isEmpty()) {
            body.add(new JsonMember("tool_choice", new JsonObject(choice)));
        }
    }

    private static boolean forced(SearchRequest search) {
        return switch (search) {
            case SearchRequest.Off ignored -> false;
            case SearchRequest.OnDemand ignored -> false;
            case SearchRequest.Forced ignored -> true;
            case SearchRequest.Available available -> available.forced();
        };
    }

    private static void options(List<JsonMember> body, Generation generation) {
        var output = new ArrayList<JsonMember>();
        generation.reasoning().effort().ifPresent(effort -> {
            var disabled = effort == ReasoningEffort.NONE;
            body.add(new JsonMember("thinking", object(field("type", disabled ? "disabled" : "adaptive"))));
            if (!disabled) {
                output.add(field("effort", effort.spelling()));
            }
        });
        if (generation.format() instanceof AnswerFormat.JsonSchema schema) {
            output.add(new JsonMember(
                    "format", object(field("type", "json_schema"), new JsonMember("schema", schema.schema()))));
        }
        if (!output.isEmpty()) {
            body.add(new JsonMember("output_config", new JsonObject(output)));
        }
    }
}
