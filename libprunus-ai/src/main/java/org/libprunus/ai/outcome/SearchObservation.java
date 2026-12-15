package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

public final class SearchObservation {

    record CompletenessReasons(Set<SearchIncompleteReason> reasons) {
        CompletenessReasons {
            BuilderLifecycle.require(reasons, "search reasons", OUTCOME, PLURAL);
            reasons = OUTCOME.copyOf(reasons, "search reasons");
        }

        SearchCompleteness state() {
            if (reasons.contains(SearchIncompleteReason.ITEM_CONFLICT)) {
                return SearchCompleteness.CONFLICT;
            }
            return reasons.isEmpty() ? SearchCompleteness.COMPLETE : SearchCompleteness.INCOMPLETE;
        }
    }

    private final SearchIdentity identity;
    private final SearchItemStatus status;
    private final SearchAction action;
    private final CompletenessReasons completenessReasons;

    SearchObservation(
            SearchIdentity identity,
            SearchItemStatus status,
            SearchAction action,
            CompletenessReasons completenessReasons) {
        BuilderLifecycle.require(identity, "search identity", OUTCOME);
        BuilderLifecycle.require(status, "search item status", OUTCOME);
        BuilderLifecycle.require(action, "search action", OUTCOME);
        BuilderLifecycle.require(completenessReasons, "search completeness", OUTCOME);
        boolean missing = completenessReasons.reasons().contains(SearchIncompleteReason.ACTION_MISSING);
        boolean unrecognized = completenessReasons.reasons().contains(SearchIncompleteReason.ACTION_UNRECOGNIZED);
        if (action instanceof SearchAction.Unknown ? missing == unrecognized : missing || unrecognized) {
            throw OUTCOME.invalid(RefusalRule.CONSTRAINT, "search action", "Reasons must agree with the search action");
        }
        this.identity = identity;
        this.status = status;
        this.action = action;
        this.completenessReasons = completenessReasons;
    }

    @NotApi
    public static SearchObservation of(
            SearchIdentity identity,
            SearchItemStatus status,
            SearchAction action,
            Set<SearchIncompleteReason> reasons) {
        return new SearchObservation(identity, status, action, new CompletenessReasons(reasons));
    }

    public SearchIdentity identity() {
        return identity;
    }

    public SearchItemStatus status() {
        return status;
    }

    public SearchCompleteness completeness() {
        return completenessReasons.state();
    }

    public SearchAction action() {
        return action;
    }

    public Set<SearchIncompleteReason> reasons() {
        return completenessReasons.reasons();
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof SearchObservation value
                && identity.equals(value.identity)
                && status == value.status
                && action.equals(value.action)
                && completenessReasons.equals(value.completenessReasons);
    }

    @Override
    public int hashCode() {
        int hash = 31 * identity.hashCode() + status.hashCode();
        hash = 31 * hash + action.hashCode();
        return 31 * hash + completenessReasons.hashCode();
    }
}
