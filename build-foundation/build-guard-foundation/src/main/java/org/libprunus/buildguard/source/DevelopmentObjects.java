package org.libprunus.buildguard.source;

import java.util.Map;
import java.util.Set;

public record DevelopmentObjects(Map<String, Origin> sourceOrigins, Map<String, Set<String>> definingSources) {
    public DevelopmentObjects {
        sourceOrigins = Map.copyOf(sourceOrigins);
        var definitions = new java.util.HashMap<String, Set<String>>();
        for (var entry : definingSources.entrySet()) {
            var sources = Set.copyOf(entry.getValue());
            if (sources.isEmpty() || !sourceOrigins.keySet().containsAll(sources)) {
                throw new IllegalArgumentException("Missing source provenance for " + entry.getKey());
            }
            definitions.put(entry.getKey(), sources);
        }
        definingSources = Map.copyOf(definitions);
    }

    public static final FactKey<DevelopmentObjects> FACT = new FactKey<>(
            InputKind.TEXT_BUILD, "publication-provenance", "object-definitions/v1", DevelopmentObjects.class);
}
