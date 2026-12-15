package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.outcome.ReportedUrl;
import org.libprunus.ai.outcome.SearchAction;
import org.libprunus.ai.outcome.SearchAction.Presence;
import org.libprunus.ai.outcome.SearchIdentity;
import org.libprunus.ai.outcome.SearchIncompleteReason;
import org.libprunus.ai.outcome.SearchItemStatus;
import org.libprunus.ai.outcome.SearchObservation;
import org.libprunus.ai.outcome.SearchPattern;
import org.libprunus.ai.outcome.SearchSource;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

record ResponsesSearchEvidence(String item, SearchAction action, Optional<SearchIncompleteReason> incomplete) {
    static final class Stream {
        private record Entry(long index, ResponsesSearchEvidence evidence) {}

        private final Map<SearchIdentity, Entry> items = new LinkedHashMap<>();
        private final Map<Long, SearchIdentity> positions = new HashMap<>();

        Optional<ResponsesSearchEvidence> record(SearchIdentity identity, long index, JsonValue item) {
            var observed = read(identity.item().text(), item);
            var prior = items.get(identity);
            var occupant = positions.putIfAbsent(index, identity);
            if (occupant != null && !occupant.equals(identity)) {
                items.computeIfPresent(
                        occupant,
                        (key, entry) -> new Entry(index, entry.evidence().conflict()));
                observed = observed.conflict();
            }
            if (prior != null) {
                observed = prior.index() == index
                        ? prior.evidence().reconcile(observed)
                        : prior.evidence().conflict();
                if (observed == prior.evidence()) return Optional.empty();
            }
            items.put(identity, new Entry(index, observed));
            return Optional.of(observed);
        }

        List<SearchObservation> facts() {
            var facts = new ArrayList<SearchObservation>(items.size());
            items.forEach((identity, entry) -> facts.add(entry.evidence().observe(identity)));
            return facts;
        }

        final class Settlement {
            private final Map<String, Entry> settled = new LinkedHashMap<>();

            private Settlement() {
                items.forEach((identity, entry) -> settled.put(identity.item().text(), entry));
            }

            private void conflict(String item) {
                settled.computeIfPresent(
                        item,
                        (key, prior) ->
                                new Entry(prior.index(), prior.evidence().conflict()));
            }

            void reject(long index, @Nullable String item) {
                var occupant = positions.get(index);
                if (occupant != null) conflict(occupant.item().text());
                if (item != null) conflict(item);
            }

            void accept(long index, ResponsesSearchEvidence evidence) {
                var occupant = positions.get(index);
                String item = evidence.item();
                if (occupant != null && !occupant.item().text().equals(item)) {
                    conflict(occupant.item().text());
                    evidence = evidence.conflict();
                }
                var prior = settled.get(item);
                if (prior != null) {
                    evidence = prior.index() == index
                            ? prior.evidence().settle(evidence)
                            : prior.evidence().conflict();
                }
                settled.put(item, new Entry(index, evidence));
            }

            List<ResponsesSearchEvidence> ordered() {
                var entries = settled.values().stream();
                if (!items.isEmpty()) entries = entries.sorted(Comparator.comparingLong(Entry::index));
                return entries.map(Entry::evidence).toList();
            }
        }

        Settlement settlement() {
            return new Settlement();
        }
    }

    private enum ActionKind {
        OPEN_PAGE("open_page"),
        FIND_IN_PAGE("find_in_page"),
        SEARCH("search"),
        UNKNOWN;

        private static final Map<String, ActionKind> BY_SPELLING =
                ResponsesWireKinds.index(values(), kind -> kind.spelling);
        private final @Nullable String spelling;

        ActionKind(String spelling) {
            this.spelling = spelling;
        }

        ActionKind() {
            spelling = null;
        }

        static ActionKind of(@Nullable String spelling) {
            return spelling == null ? UNKNOWN : BY_SPELLING.getOrDefault(spelling, UNKNOWN);
        }
    }

    static ResponsesSearchEvidence read(String id, JsonValue item) {
        var value = member(item, "action");
        String kind = string(value, "type");
        if (kind == null) {
            return unknown(
                    id, value == null ? SearchIncompleteReason.ACTION_MISSING : SearchIncompleteReason.FIELDS_MISSING);
        }
        return switch (ActionKind.of(kind)) {
            case OPEN_PAGE -> {
                var url = url(member(value, "url"));
                if (url == null) yield unknown(id, SearchIncompleteReason.FIELDS_MISSING);
                yield new ResponsesSearchEvidence(
                        id,
                        new SearchAction.Open(url),
                        url instanceof ReportedUrl.Value
                                ? Optional.empty()
                                : Optional.of(SearchIncompleteReason.FIELDS_MISSING));
            }
            case FIND_IN_PAGE -> {
                String pattern = string(value, "pattern");
                var target = url(member(value, "url"));
                yield pattern == null || target == null
                        ? unknown(id, SearchIncompleteReason.FIELDS_MISSING)
                        : new ResponsesSearchEvidence(
                                id,
                                new SearchAction.Find(target, new SearchPattern(pattern)),
                                target instanceof ReportedUrl.Value
                                        ? Optional.empty()
                                        : Optional.of(SearchIncompleteReason.FIELDS_MISSING));
            }
            case SEARCH -> search(id, value);
            case UNKNOWN -> unknown(id, SearchIncompleteReason.ACTION_UNRECOGNIZED);
        };
    }

    private static ResponsesSearchEvidence search(String id, @Nullable JsonValue value) {
        var queries = new ArrayList<String>();
        var queryField = member(value, "queries");
        if (presence(queryField) == Presence.VALUE && !(queryField instanceof JsonArray)) {
            return unknown(id, SearchIncompleteReason.FIELDS_MISSING);
        }
        if (queryField instanceof JsonArray array) {
            for (var query : array.elements()) {
                if (!(query instanceof JsonString text)) {
                    return unknown(id, SearchIncompleteReason.FIELDS_MISSING);
                }
                queries.add(text.value());
            }
        }
        var single = member(value, "query");
        if (presence(single) == Presence.VALUE && !(single instanceof JsonString)) {
            return unknown(id, SearchIncompleteReason.FIELDS_MISSING);
        }
        var reportedQuery = single instanceof JsonString text ? Optional.of(text.value()) : Optional.<String>empty();
        var sources = new ArrayList<SearchSource>();
        var sourceField = member(value, "sources");
        if (presence(sourceField) == Presence.VALUE && !(sourceField instanceof JsonArray)) {
            return unknown(id, SearchIncompleteReason.FIELDS_MISSING);
        }
        if (sourceField instanceof JsonArray array) {
            for (var source : array.elements()) {
                String type = string(source, "type");
                var address = url(member(source, "url"));
                if (type == null || address == null || !(source instanceof JsonObject object)) {
                    return unknown(id, SearchIncompleteReason.FIELDS_MISSING);
                }
                sources.add(SearchSource.reported(type, address, object));
            }
        }
        var presences =
                new SearchAction.Search.Presences(presence(queryField), presence(single), presence(sourceField));
        return searchEvidence(id, SearchAction.Search.reported(queries, reportedQuery, sources, presences));
    }

    private static Presence presence(@Nullable JsonValue value) {
        if (value == null) return Presence.ABSENT;
        return value instanceof JsonNull ? Presence.NULL : Presence.VALUE;
    }

    private static ResponsesSearchEvidence searchEvidence(String id, SearchAction.Search action) {
        return new ResponsesSearchEvidence(
                id,
                action,
                action.queries().isEmpty() && action.reportedQuery().isEmpty()
                        ? Optional.of(SearchIncompleteReason.FIELDS_MISSING)
                        : Optional.empty());
    }

    private static @Nullable ReportedUrl url(@Nullable JsonValue value) {
        if (value == null) return new ReportedUrl.Absent();
        if (value instanceof JsonNull) return new ReportedUrl.Null();
        return value instanceof JsonString text ? new ReportedUrl.Value(text.value()) : null;
    }

    SearchObservation observe(SearchIdentity identity) {
        return SearchObservation.of(identity, SearchItemStatus.COMPLETED, action, reasons());
    }

    /** An unknown action always names why it is unknown, as {@link SearchObservation} requires. */
    private Set<SearchIncompleteReason> reasons() {
        var reasons = EnumSet.noneOf(SearchIncompleteReason.class);
        incomplete.ifPresent(reasons::add);
        if (action instanceof SearchAction.Unknown
                && !reasons.contains(SearchIncompleteReason.ACTION_MISSING)
                && !reasons.contains(SearchIncompleteReason.ACTION_UNRECOGNIZED)) {
            reasons.add(SearchIncompleteReason.ACTION_UNRECOGNIZED);
        }
        return reasons;
    }

    private enum Revision {
        STREAM,
        TERMINAL
    }

    ResponsesSearchEvidence reconcile(ResponsesSearchEvidence next) {
        return reconcile(next, Revision.STREAM);
    }

    ResponsesSearchEvidence settle(ResponsesSearchEvidence terminal) {
        return reconcile(terminal, Revision.TERMINAL);
    }

    private ResponsesSearchEvidence reconcile(ResponsesSearchEvidence next, Revision revision) {
        if (!item.equals(next.item)) {
            throw new IllegalArgumentException("Search item identity changed");
        }
        if (equals(next) || incomplete.orElse(null) == SearchIncompleteReason.ITEM_CONFLICT) {
            return this;
        }
        if (next.incomplete.orElse(null) == SearchIncompleteReason.ITEM_CONFLICT) return conflict();
        if (action instanceof SearchAction.Search first && next.action instanceof SearchAction.Search last) {
            if (disagrees(first.queriesState(), last.queriesState(), first.queries(), last.queries())
                    || disagrees(
                            first.reportedQueryState(),
                            last.reportedQueryState(),
                            first.reportedQuery(),
                            last.reportedQuery())
                    || revision == Revision.STREAM
                            && disagrees(first.sourcesState(), last.sourcesState(), first.sources(), last.sources())) {
                return conflict();
            }
            // The terminal source list can be revised after the action completes.
            var queries = first.queriesState() == Presence.ABSENT ? last : first;
            var reportedQueryAction = first.reportedQueryState() == Presence.ABSENT ? last : first;
            var sources = last.sourcesState() == Presence.ABSENT ? first : last;
            var presences = new SearchAction.Search.Presences(
                    queries.queriesState(), reportedQueryAction.reportedQueryState(), sources.sourcesState());
            var merged = SearchAction.Search.reported(
                    queries.queries(), reportedQueryAction.reportedQuery(), sources.sources(), presences);
            return merged.equals(first) ? this : searchEvidence(item, merged);
        }
        if (extendsEvidence(this, next)) {
            return next;
        }
        return extendsEvidence(next, this) ? this : conflict();
    }

    private static boolean disagrees(Presence prior, Presence next, Object original, Object revision) {
        return prior != Presence.ABSENT && next != Presence.ABSENT && (prior != next || !original.equals(revision));
    }

    ResponsesSearchEvidence conflict() {
        return new ResponsesSearchEvidence(item, action, Optional.of(SearchIncompleteReason.ITEM_CONFLICT));
    }

    private static boolean extendsEvidence(ResponsesSearchEvidence earlier, ResponsesSearchEvidence later) {
        if (earlier.incomplete.orElse(null) == SearchIncompleteReason.ACTION_MISSING) {
            return true;
        }
        return switch (earlier.action) {
            case SearchAction.Open open ->
                later.action instanceof SearchAction.Open next
                        && open.target() instanceof ReportedUrl.Absent
                        && !(next.target() instanceof ReportedUrl.Absent);
            case SearchAction.Find find ->
                later.action instanceof SearchAction.Find next
                        && find.pattern().equals(next.pattern())
                        && find.target() instanceof ReportedUrl.Absent
                        && !(next.target() instanceof ReportedUrl.Absent);
            case SearchAction.Search ignored -> false;
            case SearchAction.Unknown ignored -> false;
        };
    }

    private static ResponsesSearchEvidence unknown(String id, SearchIncompleteReason reason) {
        return new ResponsesSearchEvidence(id, new SearchAction.Unknown(), Optional.of(reason));
    }

    @Override
    public String toString() {
        return "Responses search evidence";
    }
}
