package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.lang.invoke.MethodHandles.Lookup;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.usage.Dimension;
import org.libprunus.ai.usage.NormalizedUsage;
import org.libprunus.ai.usage.Quantity;
import org.libprunus.ai.usage.WriteTierShape;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class OriginalObservations {

    private static final NormalizedUsage UNOBSERVED =
            NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT).build();
    private static final NormalizedUsage UNOBSERVED_WITHOUT_SEARCH = NormalizedUsage.builder()
            .writeTierShape(WriteTierShape.ABSENT)
            .quantity(Dimension.SEARCH, new Quantity.NotApplicable())
            .quantity(Dimension.SEARCH_BLOCKS, new Quantity.NotApplicable())
            .quantity(Dimension.SEARCH_CONTENT_TOKENS, new Quantity.NotApplicable())
            .build();
    private static final ObservedProcessing.Unverified UNVERIFIED = new ObservedProcessing.Unverified();

    private enum Eligibility {
        RECEIVED_COMPLETION,
        UNCERTAIN_ISSUANCE
    }

    private final ExchangeId exchange;
    private final TransportEvidence transport;
    private final Eligibility eligibility;
    private final @Nullable SearchExecution search;
    private Observation.@Nullable Builder facts;
    private @Nullable CallOutcome issued;

    private OriginalObservations(
            ExchangeId exchange,
            TransportEvidence transport,
            Eligibility eligibility,
            @Nullable SearchExecution search) {
        this.exchange = Objects.requireNonNull(exchange);
        this.transport = Objects.requireNonNull(transport);
        this.eligibility = eligibility;
        this.search = search;
    }

    public static Sender forSender(Lookup lookup) {
        Class<?> caller = lookup.lookupClass();
        if ((lookup.lookupModes() & Lookup.ORIGINAL) == 0
                || caller.getClassLoader() != OriginalObservations.class.getClassLoader()
                || !caller.getName().equals("org.libprunus.ai.client.CallSender")) {
            throw new IllegalArgumentException("Original send authority required");
        }
        return new Sender();
    }

    @NotApi
    public static final class Sender {
        private static final Sender HOSTED_SEARCH = new Sender(SearchExecution.UNVERIFIED);
        private final @Nullable SearchExecution search;

        private Sender() {
            this(null);
        }

        private Sender(@Nullable SearchExecution search) {
            this.search = search;
        }

        public Sender withHostedSearch() {
            return HOSTED_SEARCH;
        }

        public OriginalObservations received(
                ExchangeId original, ExchangeId received, HandoffEvidence handoff, TransportEvidence transport) {
            if (!original.equals(received)
                    || !(handoff instanceof HandoffEvidence.Proven proof)
                    || !original.equals(proof.exchange())) {
                throw new IllegalArgumentException("Completion belongs to another exchange");
            }
            return new OriginalObservations(original, transport, Eligibility.RECEIVED_COMPLETION, search);
        }

        public CallOutcome.Uncertain uncertain(ExchangeId original, TransportEvidence transport) {
            return new OriginalObservations(original, transport, Eligibility.UNCERTAIN_ISSUANCE, search).uncertain();
        }

        @NotApi
        public CallOutcome.Uncertain uncertain(ExchangeId original, TransportEvidence transport, Partial partial) {
            var observations = new OriginalObservations(original, transport, Eligibility.UNCERTAIN_ISSUANCE, search);
            if (!original.equals(partial.exchange())) {
                return observations.uncertain();
            }
            return observations.uncertain(partial);
        }
    }

    /**
     * Independently verified facts of an exchange that ended without a trusted completion.
     *
     * @param exchange the exchange the facts were read from
     * @param search the verified search actions in arrival order
     * @param usage the phase usage verified so far, when any
     */
    @NotApi
    public record Partial(ExchangeId exchange, List<SearchObservation> search, Optional<NormalizedUsage> usage) {
        public Partial {
            BuilderLifecycle.require(exchange, "partial exchange", OUTCOME);
            BuilderLifecycle.require(search, "partial search observations", OUTCOME, PLURAL);
            BuilderLifecycle.require(usage, "partial usage", OUTCOME);
            search = OUTCOME.copyOf(search, "partial search observations");
        }
    }

    public static BatchReply forBatchReply(TransportEvidence transport) {
        return new BatchReply(Objects.requireNonNull(transport));
    }

    /** Issues exactly one outcome for one provider reply to a batch write or one batch result row. */
    @NotApi
    public static final class BatchReply {
        private final TransportEvidence transport;
        private boolean issued;

        private BatchReply(TransportEvidence transport) {
            this.transport = transport;
        }

        public CallOutcome.Answered answered(ExecutedAnswer answer, NormalizedUsage usage) {
            requireReply(200, 299);
            return new CallOutcome.Answered(answer, observation(usage));
        }

        public CallOutcome.Refused refused(RefusalReason reason) {
            requireReply(400, 599);
            return new CallOutcome.Refused(reason, observation(UNOBSERVED_WITHOUT_SEARCH));
        }

        public CallOutcome.TurnedAway turnedAway(RetryAfter delay) {
            requireReply(400, 599);
            return new CallOutcome.TurnedAway(delay, observation(UNOBSERVED_WITHOUT_SEARCH));
        }

        private void requireReply(int lowest, int highest) {
            int status = transport.status().orElse(0);
            if (issued || !transport.problems().isEmpty() || status < lowest || status > highest) {
                throw new IllegalStateException("Batch reply cannot issue this outcome");
            }
            issued = true;
        }

        private Observation observation(NormalizedUsage usage) {
            return Observation.builder()
                    .transport(transport)
                    .processing(UNVERIFIED)
                    .usage(usage)
                    .build();
        }
    }

    @NotApi
    public Observation.Builder facts() {
        requireUnissued();
        var existing = facts;
        if (existing != null) {
            return existing;
        }
        var created = Observation.builder().transport(transport);
        facts = created;
        return created;
    }

    public CallOutcome.Answered answered(
            ExchangeId original, ExecutedAnswer answer, ObservedProcessing processing, NormalizedUsage usage) {
        requireCompletion(original);
        return issue(
                new CallOutcome.Answered(answer, observation(processing, usage, Optional.empty(), Optional.empty())));
    }

    @NotApi
    public CallOutcome.ToolCalls toolCalls(
            ExchangeId original, List<ToolChoice> choices, ObservedProcessing processing, NormalizedUsage usage) {
        requireCompletion(original);
        return issue(
                new CallOutcome.ToolCalls(choices, observation(processing, usage, Optional.empty(), Optional.empty())));
    }

    @NotApi
    public CallOutcome.Refused refused(ExchangeId original, RefusalReason reason, Optional<String> providerCode) {
        requireCompletion(original);
        return issue(
                new CallOutcome.Refused(reason, observation(UNVERIFIED, unobserved(), providerCode, Optional.empty())));
    }

    @NotApi
    public CallOutcome.TurnedAway turnedAway(ExchangeId original, RetryAfter delay, Optional<String> providerCode) {
        requireCompletion(original);
        return issue(new CallOutcome.TurnedAway(
                delay, observation(UNVERIFIED, unobserved(), providerCode, Optional.empty())));
    }

    public CallOutcome.Uncertain uncertain() {
        return uncertain(Optional.empty());
    }

    private CallOutcome.Uncertain uncertain(Partial partial) {
        facts().search(partial.search());
        return uncertain(partial.usage());
    }

    private CallOutcome.Uncertain uncertain(Optional<NormalizedUsage> partialUsage) {
        requireUnissued();
        var usage = partialUsage.orElseGet(this::unobserved);
        return issue(new CallOutcome.Uncertain(
                observation(UNVERIFIED, usage, Optional.empty(), Optional.of(SearchExecution.UNVERIFIED))));
    }

    public boolean owns(CallOutcome outcome) {
        return issued != null && issued == outcome;
    }

    private void requireUnissued() {
        if (issued != null) {
            throw new IllegalStateException("Original outcome already issued");
        }
    }

    private void requireCompletion(ExchangeId original) {
        if (eligibility != Eligibility.RECEIVED_COMPLETION || !exchange.equals(original) || issued != null) {
            throw new IllegalStateException("Original completion is unavailable");
        }
    }

    private <T extends CallOutcome> T issue(T outcome) {
        issued = outcome;
        return outcome;
    }

    private NormalizedUsage unobserved() {
        return search == null ? UNOBSERVED_WITHOUT_SEARCH : UNOBSERVED;
    }

    private Observation observation(
            ObservedProcessing processing,
            NormalizedUsage usage,
            Optional<String> providerCode,
            Optional<SearchExecution> forcedSearchExecution) {
        var existing = facts;
        var observation = existing != null ? existing : Observation.builder().transport(transport);
        providerCode.ifPresent(code -> observation.transport(transport.withProviderCode(code)));
        observation.processing(processing).usage(usage);
        if (search == null) {
            observation.clearSearchExecution();
        } else if (forcedSearchExecution.isPresent()) {
            observation.searchExecution(forcedSearchExecution.get());
        } else {
            observation.presetSearchExecution(search);
        }
        return observation.build();
    }
}
