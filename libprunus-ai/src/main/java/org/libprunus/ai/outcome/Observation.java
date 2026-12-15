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
import org.libprunus.ai.usage.NormalizedUsage;
import org.libprunus.core.annotation.NotApi;

public final class Observation {

    private final Optional<ResponseIdentity> response;
    private final ObservedProcessing processing;
    private final NormalizedUsage usage;
    private final TransportEvidence transport;
    private final List<SearchObservation> search;
    private final List<AnswerCitation> answerCitations;
    private final Optional<SearchExecution> searchExecution;
    private final Optional<String> reasoningSummary;
    private final Optional<String> accompanyingText;

    private Observation(Builder builder) {
        response = builder.response;
        processing = BuilderLifecycle.require(builder.processing, "observed processing", OUTCOME);
        usage = BuilderLifecycle.require(builder.usage, "normalized usage", OUTCOME);
        transport = BuilderLifecycle.require(builder.transport, "transport evidence", OUTCOME);
        search = builder.search;
        answerCitations = builder.answerCitations;
        searchExecution = builder.searchExecution;
        reasoningSummary = builder.reasoningSummary;
        accompanyingText = builder.accompanyingText;
    }

    static Builder builder() {
        return builder(PROFILE);
    }

    static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public Optional<ResponseIdentity> response() {
        return response;
    }

    public ObservedProcessing processing() {
        return processing;
    }

    public NormalizedUsage usage() {
        return usage;
    }

    public TransportEvidence transport() {
        return transport;
    }

    public List<SearchObservation> search() {
        return search;
    }

    public List<AnswerCitation> answerCitations() {
        return answerCitations;
    }

    public Optional<SearchExecution> searchExecution() {
        return searchExecution;
    }

    public Optional<String> reasoningSummary() {
        return reasoningSummary;
    }

    public Optional<String> accompanyingText() {
        return accompanyingText;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof Observation value
                && response.equals(value.response)
                && processing.equals(value.processing)
                && usage.equals(value.usage)
                && transport.equals(value.transport)
                && search.equals(value.search)
                && answerCitations.equals(value.answerCitations)
                && searchExecution.equals(value.searchExecution)
                && reasoningSummary.equals(value.reasoningSummary)
                && accompanyingText.equals(value.accompanyingText);
    }

    @Override
    public int hashCode() {
        int hash = response.hashCode();
        hash = 31 * hash + processing.hashCode();
        hash = 31 * hash + usage.hashCode();
        hash = 31 * hash + transport.hashCode();
        hash = 31 * hash + search.hashCode();
        hash = 31 * hash + answerCitations.hashCode();
        hash = 31 * hash + searchExecution.hashCode();
        hash = 31 * hash + reasoningSummary.hashCode();
        return 31 * hash + accompanyingText.hashCode();
    }

    @NotApi
    public static final class Builder {

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private Optional<ResponseIdentity> response = Optional.empty();
        private @Nullable ObservedProcessing processing;
        private @Nullable NormalizedUsage usage;
        private @Nullable TransportEvidence transport;
        private List<SearchObservation> search = List.of();
        private List<AnswerCitation> answerCitations = List.of();
        private Optional<SearchExecution> searchExecution = Optional.empty();
        private Optional<String> reasoningSummary = Optional.empty();
        private Optional<String> accompanyingText = Optional.empty();

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder response(ResponseIdentity value) {
            response = Optional.of(BuilderLifecycle.require(value, "response identity", OUTCOME));
            return this;
        }

        Builder processing(ObservedProcessing value) {
            processing = BuilderLifecycle.require(value, "observed processing", OUTCOME);
            return this;
        }

        Builder usage(NormalizedUsage value) {
            usage = BuilderLifecycle.require(value, "normalized usage", OUTCOME);
            return this;
        }

        Builder transport(TransportEvidence value) {
            transport = BuilderLifecycle.require(value, "transport evidence", OUTCOME);
            return this;
        }

        public Builder search(List<SearchObservation> value) {
            BuilderLifecycle.require(value, "search observations", OUTCOME, PLURAL);
            requireItemCount(value.size(), "search observation count", bounds.items(), OUTCOME_ITEM_COUNT);
            search = OUTCOME.copyOf(value, "search observations");
            return this;
        }

        public Builder answerCitations(List<AnswerCitation> value) {
            BuilderLifecycle.require(value, "answer citations", OUTCOME, PLURAL);
            requireItemCount(value.size(), "answer citation count", bounds.items(), OUTCOME_ITEM_COUNT);
            answerCitations = OUTCOME.copyOf(value, "answer citations");
            return this;
        }

        public Builder searchExecution(SearchExecution value) {
            searchExecution = Optional.of(BuilderLifecycle.require(value, "search execution", OUTCOME));
            return this;
        }

        public Builder reasoningSummary(String value) {
            ReportedText.require(value, "reasoning summary");
            reasoningSummary = Optional.of(value);
            return this;
        }

        public Builder accompanyingText(String value) {
            ReportedText.require(value, "accompanying text");
            accompanyingText = Optional.of(value);
            return this;
        }

        void clearSearchExecution() {
            searchExecution = Optional.empty();
        }

        void presetSearchExecution(SearchExecution value) {
            if (searchExecution.isEmpty()) {
                searchExecution = Optional.of(value);
            }
        }

        Observation build() {
            lifecycle.consume(OUTCOME, "observation");
            return new Observation(this);
        }
    }
}
