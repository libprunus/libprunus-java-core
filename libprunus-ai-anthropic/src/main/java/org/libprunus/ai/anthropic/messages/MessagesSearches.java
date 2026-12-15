package org.libprunus.ai.anthropic.messages;

import static org.libprunus.ai.anthropic.messages.MessagesJson.member;
import static org.libprunus.ai.anthropic.messages.MessagesJson.string;
import static org.libprunus.ai.outcome.SearchAction.Presence.ABSENT;
import static org.libprunus.ai.outcome.SearchAction.Presence.VALUE;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.libprunus.ai.identity.ProviderItemId;
import org.libprunus.ai.identity.ProviderResponseId;
import org.libprunus.ai.outcome.ReportedUrl;
import org.libprunus.ai.outcome.SearchAction;
import org.libprunus.ai.outcome.SearchExecution;
import org.libprunus.ai.outcome.SearchIdentity;
import org.libprunus.ai.outcome.SearchItemStatus;
import org.libprunus.ai.outcome.SearchObservation;
import org.libprunus.ai.outcome.SearchSource;
import org.libprunus.ai.wire.JsonRecordReader.ProjectionFailure;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;

final class MessagesSearches {
    private static final SearchAction.Search.Presences RESULT_PRESENCES =
            new SearchAction.Search.Presences(ABSENT, VALUE, VALUE);
    private final Map<String, String> queries = new LinkedHashMap<>();
    private final Map<String, SearchObservation> completed = new HashMap<>();

    void request(JsonValue item) {
        if ("web_search".equals(string(item, "name")) && member(item, "input") instanceof JsonObject input) {
            String id = string(item, "id");
            String query = string(input, "query");
            String previous = queries.putIfAbsent(id, query);
            if (previous != null && !query.equals(previous)) throw new ProjectionFailure();
        }
    }

    Optional<SearchObservation> result(ProviderResponseId response, JsonValue item) {
        String id = string(item, "tool_use_id");
        String query = queries.get(id);
        if (query == null || !(member(item, "content") instanceof JsonArray results)) {
            return Optional.empty();
        }
        var sources = new ArrayList<SearchSource>();
        for (var result : results.elements()) {
            if (!(result instanceof JsonObject object)) throw new ProjectionFailure();
            String type = string(result, "type");
            if (!"web_search_result".equals(type)) throw new ProjectionFailure();
            var url = new ReportedUrl.Value(string(result, "url"));
            sources.add(SearchSource.reported(type, url, object));
        }
        var action = SearchAction.Search.reported(List.of(), Optional.of(query), sources, RESULT_PRESENCES);
        var fact = SearchObservation.of(
                new SearchIdentity(response, new ProviderItemId(id)), SearchItemStatus.COMPLETED, action, Set.of());
        var previous = completed.putIfAbsent(id, fact);
        if (previous == null) return Optional.of(fact);
        if (!previous.equals(fact)) throw new ProjectionFailure();
        return Optional.empty();
    }

    List<SearchObservation> observations() {
        var ordered = new ArrayList<SearchObservation>(completed.size());
        for (String id : queries.keySet()) {
            var fact = completed.get(id);
            if (fact != null) ordered.add(fact);
        }
        return ordered;
    }

    SearchExecution execution() {
        if (!completed.isEmpty()) return SearchExecution.EXECUTED;
        return queries.isEmpty() ? SearchExecution.NOT_EXECUTED : SearchExecution.UNVERIFIED;
    }
}
