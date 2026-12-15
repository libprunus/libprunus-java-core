package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.RouteCacheRestrictions;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.search.SearchMode;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class RouteSupport {

    private final Set<SearchMode> encodableSearchModes;
    private final Set<SearchMode> forcedSearchModes;
    private final RouteCacheRestrictions cache;

    private RouteSupport(Builder builder) {
        encodableSearchModes = require(builder.encodableSearchModes, "encodable search modes", DEFAULT, PLURAL);
        forcedSearchModes = require(builder.forcedSearchModes, "forced search modes", DEFAULT, PLURAL);
        cache = require(builder.cache, "route cache support", DEFAULT);
        if (forcedSearchModes.contains(SearchMode.OFF) || !encodableSearchModes.containsAll(forcedSearchModes)) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT,
                    "forced search modes",
                    "Forced search modes must be active encodable modes");
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public Set<SearchMode> encodableSearchModes() {
        return encodableSearchModes;
    }

    public Set<SearchMode> forcedSearchModes() {
        return forcedSearchModes;
    }

    RouteCacheRestrictions cache() {
        return cache;
    }

    @NotApi
    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable Set<SearchMode> encodableSearchModes;
        private @Nullable Set<SearchMode> forcedSearchModes;
        private @Nullable RouteCacheRestrictions cache;

        private Builder() {}

        public Builder encodableSearchModes(Set<SearchMode> modes) {
            encodableSearchModes = searchModes(modes, "encodable search modes");
            return this;
        }

        public Builder forcedSearchModes(Set<SearchMode> modes) {
            forcedSearchModes = searchModes(modes, "forced search modes");
            return this;
        }

        public Builder cache(RouteCacheRestrictions cache) {
            this.cache = require(cache, "route cache support", DEFAULT);
            return this;
        }

        public RouteSupport build() {
            lifecycle.consume(DEFAULT, "route support");
            return new RouteSupport(this);
        }

        private static Set<SearchMode> searchModes(Set<SearchMode> modes, String subject) {
            requireItemCount(require(modes, subject, DEFAULT).size(), subject, SearchMode.values().length, ITEM_COUNT);
            for (Object mode : modes) {
                if (!(mode instanceof SearchMode)) {
                    throw DEFAULT.invalid(RefusalRule.CONSTRAINT, subject, "Search modes must be recognized");
                }
            }
            return Set.copyOf(modes);
        }
    }
}
