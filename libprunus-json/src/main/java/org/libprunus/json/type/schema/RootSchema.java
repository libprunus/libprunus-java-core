package org.libprunus.json.type.schema;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.libprunus.json.type.TypePlan;
import org.libprunus.json.type.TypePlan.Pointer;

public record RootSchema(TypePlan plan) {
    public record Guides(List<String> vocabulary, List<String> sections, Map<Pointer, String> documentation) {
        public Guides {
            vocabulary = List.copyOf(vocabulary);
            sections = List.copyOf(sections);
            documentation = Collections.unmodifiableMap(new LinkedHashMap<>(documentation));
        }

        @Override
        public String toString() {
            return "Guides";
        }
    }
}
