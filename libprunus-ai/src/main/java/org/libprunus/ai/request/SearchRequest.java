package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.libprunus.ai.search.SearchDomains;
import org.libprunus.ai.search.SearchMode;

public sealed interface SearchRequest
        permits SearchRequest.Off, SearchRequest.OnDemand, SearchRequest.Forced, SearchRequest.Available {
    record Off() implements SearchRequest {}

    /** Hosted search available at the model's discretion. */
    record OnDemand(SearchMode mode, SearchDomains domains) implements SearchRequest {

        public OnDemand {
            requireActive(mode, domains, "On-demand search requires an active mode");
        }
    }

    record Forced(SearchMode mode, SearchDomains domains) implements SearchRequest {

        public Forced {
            requireActive(mode, domains, "Forced search requires an active mode");
        }
    }

    /**
     * Every registered method exposed together under one shared remaining bound. Iteration order is the registration
     * order.
     */
    record Available(Map<SearchMode, SearchDomains> modes, boolean forced) implements SearchRequest {

        public Available {
            require(modes, "search modes", DEFAULT, PLURAL);
            DEFAULT.requireNonempty(!modes.isEmpty(), "search modes");
            var ordered = new LinkedHashMap<SearchMode, SearchDomains>();
            modes.forEach((mode, domains) -> {
                requireActive(mode, domains, "Available search requires active modes");
                ordered.put(mode, domains);
            });
            modes = Collections.unmodifiableMap(ordered);
        }
    }

    private static void requireActive(SearchMode mode, SearchDomains domains, String message) {
        SearchMode.requireActive(mode, message);
        require(domains, "search domains", DEFAULT, PLURAL);
    }
}
