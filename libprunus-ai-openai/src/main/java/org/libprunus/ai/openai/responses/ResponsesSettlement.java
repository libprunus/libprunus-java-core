package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.string;
import static org.libprunus.ai.outcome.ProcessingEvidenceBasis.TRUSTED_RESPONSE;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import org.libprunus.ai.identity.ProviderItemId;
import org.libprunus.ai.identity.ProviderResponseId;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.ServiceTier;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.Status;
import org.libprunus.ai.outcome.ObservedProcessing;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.ReportedUrl;
import org.libprunus.ai.outcome.ResponseIdentity;
import org.libprunus.ai.outcome.SearchIdentity;
import org.libprunus.ai.protocol.SingleCallDecoder.Decoded;
import org.libprunus.ai.protocol.SingleCallDecoder.VerifiedTurn;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.json.JsonObject;

/** Issues the original outcome of a trusted completion with the facts read from it. */
final class ResponsesSettlement {
    private ResponsesSettlement() {}

    static Decoded settle(
            OriginalAttempt original,
            ResponsesRequest.Prepared prepared,
            ResponsesCompletion completion,
            JsonObject terminal,
            Optional<VerifiedTurn> continuation,
            Predicate<ReportedUrl.Value> citationDestination,
            JsonRecordReader reader,
            OriginalObservations observations) {
        var response = new ProviderResponseId(Objects.requireNonNull(string(terminal, "id")));
        var processing = processing(prepared, terminal);
        var usage = completion.usage();
        var searches = completion.searches().stream()
                .map(evidence -> evidence.observe(new SearchIdentity(response, new ProviderItemId(evidence.item()))))
                .toList();
        var citations = completion.citations().stream()
                .flatMap(
                        content -> content
                                .project(
                                        Optional.empty(),
                                        ResponsesCitations.Unit.UNVERIFIED,
                                        citationDestination,
                                        reader)
                                .stream())
                .toList();
        var facts = observations
                .facts()
                .response(new ResponseIdentity(
                        response, prepared.route().plan().model().identity()));
        if (!searches.isEmpty()) {
            facts.search(searches);
        }
        if (!citations.isEmpty()) {
            facts.answerCitations(citations);
        }
        completion.searchExecution().ifPresent(facts::searchExecution);
        completion.reasoningSummary().ifPresent(facts::reasoningSummary);
        return switch (completion.output()) {
            case ResponsesCompletion.Answered answered -> {
                var answer = answered.answer();
                answered.accompanyingText().ifPresent(facts::accompanyingText);
                var outcome = observations.answered(original.exchange(), answer, processing, usage);
                yield new Decoded(original.exchange(), outcome, continuation);
            }
            case ResponsesCompletion.Selected selected -> {
                if (!selected.accompanyingText().isEmpty()) {
                    facts.accompanyingText(selected.accompanyingText());
                }
                var outcome = observations.toolCalls(original.exchange(), selected.choices(), processing, usage);
                yield new Decoded(original.exchange(), outcome, continuation);
            }
        };
    }

    private static ObservedProcessing processing(ResponsesRequest.Prepared prepared, JsonObject terminal) {
        var boundRoute = prepared.wire().defaultTierRoute().orElse(null);
        if (boundRoute == null
                || !boundRoute.equals(prepared.route().operation())
                || Status.of(string(terminal, "status")) != Status.COMPLETED) {
            return new ObservedProcessing.Unverified();
        }
        return switch (ServiceTier.of(string(terminal, ServiceTier.FIELD))) {
            case DEFAULT -> new ObservedProcessing.Verified(boundRoute.processing(), TRUSTED_RESPONSE);
            case FLEX, SCALE, PRIORITY, FAST, ULTRAFAST -> new ObservedProcessing.Mismatch(TRUSTED_RESPONSE);
            case AUTO -> new ObservedProcessing.Unverified();
            case null -> new ObservedProcessing.Unverified();
        };
    }
}
