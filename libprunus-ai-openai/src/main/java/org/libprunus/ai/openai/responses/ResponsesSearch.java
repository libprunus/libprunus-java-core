package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.bool;
import static org.libprunus.ai.openai.responses.ResponsesJson.field;
import static org.libprunus.ai.openai.responses.ResponsesJson.object;

import java.util.ArrayList;
import java.util.List;
import org.libprunus.ai.request.SearchRequest;
import org.libprunus.ai.search.SearchDomains;
import org.libprunus.ai.search.SearchMode;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

final class ResponsesSearch {
    private static final JsonMember WEB_SEARCH = field("type", "web_search");
    private static final JsonMember REQUIRED = new JsonMember(
            "tool_choice",
            object(
                    field("type", "allowed_tools"),
                    field("mode", "required"),
                    new JsonMember("tools", new JsonArray(List.of(object(WEB_SEARCH))))));

    private ResponsesSearch() {}

    static void append(SearchRequest search, List<JsonValue> tools, ResponsesCountInput.Writer request) {
        append(search, tools, request, java.util.OptionalInt.empty());
    }

    static void append(
            SearchRequest search,
            List<JsonValue> tools,
            ResponsesCountInput.Writer request,
            java.util.OptionalInt budget) {
        if (!(search instanceof SearchRequest.Off) && budget.isPresent()) {
            if (budget.getAsInt() <= 0) {
                if (forced(search)) {
                    throw new IllegalArgumentException("No search calls remain");
                }
                return;
            }
            request.createOnly(new JsonMember(
                    "max_tool_calls", new org.libprunus.json.JsonNumber(Integer.toString(budget.getAsInt()))));
        }
        switch (search) {
            case SearchRequest.Off ignored -> {}
            case SearchRequest.OnDemand active -> {
                tools.add(tool(active.mode(), active.domains()));
                request.includeSources();
            }
            case SearchRequest.Forced forced -> {
                tools.add(tool(forced.mode(), forced.domains()));
                request.includeSources();
                request.shared(REQUIRED);
            }
            case SearchRequest.Available available -> {
                available.modes().forEach((mode, domains) -> tools.add(tool(mode, domains)));
                request.includeSources();
                if (available.forced()) {
                    request.shared(REQUIRED);
                }
            }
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

    private static JsonObject tool(SearchMode mode, SearchDomains domains) {
        var fields = new ArrayList<JsonMember>();
        fields.add(WEB_SEARCH);
        fields.add(new JsonMember(
                "external_web_access",
                switch (mode) {
                    case OFFLINE -> bool(false);
                    case NETWORK -> bool(true);
                    case OFF -> throw new IllegalArgumentException("Inactive search tool");
                }));
        if (domains instanceof SearchDomains.Named named) {
            var names = named.domains().stream()
                    .<JsonValue>map(domain -> new JsonString(domain.ascii()))
                    .toList();
            fields.add(new JsonMember("filters", object(new JsonMember("allowed_domains", new JsonArray(names)))));
        }
        return new JsonObject(fields);
    }
}
