package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;

final class ResponsesDefinitions {
    private static final String PREFIX = "#/$defs/";
    static final ResponsesDefinitions NONE = new ResponsesDefinitions(Map.of());
    private final Map<String, JsonObject> byName;

    private ResponsesDefinitions(Map<String, JsonObject> byName) {
        this.byName = byName;
    }

    static @Nullable ResponsesDefinitions of(JsonObject root) {
        var declared = member(root, "$defs");
        if (declared == null) return NONE;
        if (!(declared instanceof JsonObject object)) return null;
        var bodies = new LinkedHashMap<String, JsonObject>();
        for (var entry : object.members()) {
            if (!(entry.value() instanceof JsonObject body) || bodies.putIfAbsent(entry.name(), body) != null) {
                return null;
            }
        }
        var definitions = new ResponsesDefinitions(bodies);
        return definitions.acyclic() ? definitions : null;
    }

    @Nullable
    JsonObject resolve(String reference) {
        return reference.startsWith(PREFIX) ? byName.get(reference.substring(PREFIX.length())) : null;
    }

    Collection<JsonObject> bodies() {
        return byName.values();
    }

    private boolean acyclic() {
        var inbound = new HashMap<String, Integer>();
        var successors = new HashMap<String, List<String>>();
        byName.keySet().forEach(name -> inbound.put(name, 0));
        byName.forEach((name, body) -> {
            var targets = targets(body);
            successors.put(name, targets);
            targets.forEach(target -> inbound.merge(target, 1, Integer::sum));
        });
        var ready = new ArrayDeque<String>();
        inbound.forEach((name, count) -> {
            if (count == 0) ready.push(name);
        });
        int settled = 0;
        while (!ready.isEmpty()) {
            settled++;
            for (var target : successors.getOrDefault(ready.pop(), List.of())) {
                if (inbound.merge(target, -1, Integer::sum) == 0) ready.push(target);
            }
        }
        return settled == byName.size();
    }

    private List<String> targets(JsonObject body) {
        var targets = new ArrayList<String>();
        var pending = new ArrayDeque<JsonObject>();
        pending.push(body);
        while (!pending.isEmpty()) {
            var node = pending.pop();
            if (member(node, "$ref") instanceof JsonString reference
                    && reference.value().startsWith(PREFIX)
                    && byName.containsKey(reference.value().substring(PREFIX.length()))) {
                targets.add(reference.value().substring(PREFIX.length()));
            }
            for (var key : List.of("anyOf", "oneOf")) {
                if (member(node, key) instanceof JsonArray alternatives) {
                    for (var alternative : alternatives.elements()) {
                        if (alternative instanceof JsonObject child) pending.push(child);
                    }
                }
            }
        }
        return targets;
    }
}
