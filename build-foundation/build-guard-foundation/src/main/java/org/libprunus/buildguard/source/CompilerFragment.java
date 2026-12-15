package org.libprunus.buildguard.source;

import java.util.Map;

public record CompilerFragment(String schema, String task, Map<String, CompilerFacts> sources) {
    public CompilerFragment {
        sources = Map.copyOf(sources);
    }
}
