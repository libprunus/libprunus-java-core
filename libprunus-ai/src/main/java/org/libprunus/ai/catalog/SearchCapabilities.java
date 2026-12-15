package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.search.DomainName;
import org.libprunus.ai.search.SearchDomains;
import org.libprunus.ai.search.SearchMode;

public final class SearchCapabilities {

    private final Map<SearchMode, SearchDomains> domains;
    private final boolean canForceSearch;

    private SearchCapabilities(Builder builder) {
        domains = canonicalCoverage(builder);
        canForceSearch = builder.canForceSearch;
        if (canForceSearch && domains.isEmpty()) {
            throw RuleRefusal.refused(
                    RefusalRule.ACTIVE_DOMAIN_COVERAGE,
                    "search coverage",
                    new IllegalArgumentException("Forced search requires active domain coverage"));
        }
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public Map<SearchMode, SearchDomains> domains() {
        return domains;
    }

    public boolean canForceSearch() {
        return canForceSearch;
    }

    private static Map<SearchMode, SearchDomains> canonicalCoverage(Builder builder) {
        var namedDomains = builder.namedDomains;
        if (namedDomains == null) {
            require(builder.domains, "domains", DEFAULT, PLURAL);
        }
        Map<SearchMode, SearchDomains> coverage = new EnumMap<>(SearchMode.class);
        if (builder.domains != null) {
            for (var entry : builder.domains.entrySet()) {
                SearchMode mode = entry.getKey();
                requireActiveCoverage(mode);
                coverage.put(
                        mode,
                        switch (require(entry.getValue(), "search domain coverage", DEFAULT)) {
                            case SearchDomains.All all -> all;
                            case SearchDomains.Named named -> canonicalNamedDomains(named.domains(), builder.bounds);
                        });
            }
        }
        if (namedDomains != null) {
            namedDomains.forEach((mode, names) -> {
                if (coverage.containsKey(mode)) {
                    throw DEFAULT.invalid(
                            RefusalRule.DUPLICATE, "search mode", "Search mode already has domain coverage");
                }
                coverage.put(mode, canonicalNamedDomains(names, builder.bounds));
            });
        }
        return Collections.unmodifiableMap(coverage);
    }

    private static void requireActiveCoverage(SearchMode mode) {
        SearchMode.requireActive(mode, "Search domain coverage requires an active mode");
    }

    private static SearchDomains.Named canonicalNamedDomains(List<DomainName> domains, ConstructionBounds bounds) {
        requireItemCount(domains.size(), "search domains", bounds.items(), ITEM_COUNT);
        Map<String, DomainName> distinct = HashMap.newHashMap(domains.size());
        for (DomainName domain : domains) {
            require(domain, "search domain", DEFAULT);
            distinct.putIfAbsent(domain.ascii(), domain);
        }

        List<DomainName> uncovered = new ArrayList<>(distinct.size());
        for (DomainName domain : distinct.values()) {
            if (!hasParent(domain.ascii(), distinct)) {
                uncovered.add(domain);
            }
        }
        uncovered.sort(Comparator.comparing(DomainName::ascii));
        return new SearchDomains.Named(uncovered, bounds);
    }

    private static boolean hasParent(String name, Map<String, DomainName> domains) {
        for (int dot = name.indexOf('.'); dot >= 0; dot = name.indexOf('.', dot + 1)) {
            if (domains.containsKey(name.substring(dot + 1))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof SearchCapabilities value
                && domains.equals(value.domains)
                && canForceSearch == value.canForceSearch;
    }

    @Override
    public int hashCode() {
        return 31 * domains.hashCode() + Boolean.hashCode(canForceSearch);
    }

    public static final class Builder {

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable Map<SearchMode, List<DomainName>> namedDomains;
        private @Nullable Map<SearchMode, SearchDomains> domains;
        private boolean canForceSearch;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder domains(Map<SearchMode, SearchDomains> value) {
            domains = require(value, "domains", DEFAULT, PLURAL);
            return this;
        }

        public Builder namedDomains(SearchMode mode, List<DomainName> value) {
            requireActiveCoverage(mode);
            require(value, "search domains", DEFAULT, PLURAL);
            if (namedDomains == null) {
                namedDomains = new EnumMap<>(SearchMode.class);
            }
            namedDomains.put(mode, value);
            return this;
        }

        public Builder canForceSearch(boolean value) {
            canForceSearch = value;
            return this;
        }

        public SearchCapabilities build() {
            lifecycle.consume(DEFAULT, "search capabilities");
            return new SearchCapabilities(this);
        }
    }
}
