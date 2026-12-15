package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.ConstructionBounds.OUTCOME_ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

public sealed interface SearchAction
        permits SearchAction.Search, SearchAction.Open, SearchAction.Find, SearchAction.Unknown {

    enum Presence {
        ABSENT,
        NULL,
        VALUE
    }

    final class Search implements SearchAction {
        @NotApi
        public record Presences(Presence queries, Presence reportedQuery, Presence sources) {
            public Presences {
                BuilderLifecycle.require(queries, "search queries state", OUTCOME);
                BuilderLifecycle.require(reportedQuery, "search query state", OUTCOME);
                BuilderLifecycle.require(sources, "search sources state", OUTCOME);
            }
        }

        private final List<String> queries;
        private final Optional<String> reportedQuery;
        private final List<SearchSource> sources;
        private final Presences presences;

        @NotApi
        public Search(List<String> queries, Optional<String> reportedQuery, List<SearchSource> sources) {
            this(queries, reportedQuery, sources, PROFILE);
        }

        Search(
                List<String> queries,
                Optional<String> reportedQuery,
                List<SearchSource> sources,
                ConstructionBounds bounds) {
            this(queries, reportedQuery, sources, bounds, Optional.empty());
        }

        @NotApi
        public static Search reported(
                List<String> queries, Optional<String> reportedQuery, List<SearchSource> sources, Presences presences) {
            return new Search(queries, reportedQuery, sources, PROFILE, Optional.of(presences));
        }

        private Search(
                List<String> queries,
                Optional<String> reportedQuery,
                List<SearchSource> sources,
                ConstructionBounds bounds,
                Optional<Presences> presences) {
            requireBounds(bounds);
            BuilderLifecycle.require(queries, "search queries", OUTCOME, PLURAL);
            BuilderLifecycle.require(reportedQuery, "reported query state", OUTCOME);
            BuilderLifecycle.require(sources, "search sources", OUTCOME, PLURAL);
            requireItemCount(queries.size(), "search query count", bounds.items(), OUTCOME_ITEM_COUNT);
            requireItemCount(sources.size(), "search source count", bounds.items(), OUTCOME_ITEM_COUNT);
            queries = OUTCOME.copyOf(queries, "search queries");
            sources = OUTCOME.copyOf(sources, "search sources");
            queries.forEach(query -> ReportedText.require(query, "search query"));
            reportedQuery.ifPresent(query -> ReportedText.require(query, "reported query"));
            this.queries = queries;
            this.reportedQuery = reportedQuery;
            this.sources = sources;
            this.presences = presences.orElseGet(() -> new Presences(
                    this.queries.isEmpty() ? Presence.ABSENT : Presence.VALUE,
                    this.reportedQuery.isEmpty() ? Presence.ABSENT : Presence.VALUE,
                    this.sources.isEmpty() ? Presence.ABSENT : Presence.VALUE));
            if ((!queries.isEmpty() && queriesState() != Presence.VALUE)
                    || (reportedQuery.isPresent() != (reportedQueryState() == Presence.VALUE))
                    || (!sources.isEmpty() && sourcesState() != Presence.VALUE)) {
                throw OUTCOME.invalid(RefusalRule.CONSTRAINT, "search fields", "Search fields must match their states");
            }
        }

        public Presence queriesState() {
            return presences.queries();
        }

        public Presence reportedQueryState() {
            return presences.reportedQuery();
        }

        public Presence sourcesState() {
            return presences.sources();
        }

        public List<String> queries() {
            return queries;
        }

        public Optional<String> reportedQuery() {
            return reportedQuery;
        }

        public List<SearchSource> sources() {
            return sources;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Search value
                    && queries.equals(value.queries)
                    && reportedQuery.equals(value.reportedQuery)
                    && sources.equals(value.sources)
                    && presences.equals(value.presences);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * (31 * queries.hashCode() + reportedQuery.hashCode()) + sources.hashCode())
                    + presences.hashCode();
        }

        @Override
        public String toString() {
            return "Search action";
        }
    }

    record Open(ReportedUrl target) implements SearchAction {
        public Open {
            BuilderLifecycle.require(target, "open action url state", OUTCOME);
        }
    }

    record Find(ReportedUrl target, SearchPattern pattern) implements SearchAction {
        public Find {
            BuilderLifecycle.require(target, "find action url state", OUTCOME);
            BuilderLifecycle.require(pattern, "find pattern", OUTCOME);
        }
    }

    record Unknown() implements SearchAction {}
}
