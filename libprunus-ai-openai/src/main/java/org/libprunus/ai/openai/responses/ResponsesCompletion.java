package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.libprunus.ai.identity.ProviderCallId;
import org.libprunus.ai.identity.ProviderItemId;
import org.libprunus.ai.identity.ProviderResponseId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.ItemKind;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.PartKind;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.Role;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.Status;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.SummaryKind;
import org.libprunus.ai.outcome.AnswerContentIdentity;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.outcome.ExecutedRefusal;
import org.libprunus.ai.outcome.OutputProblem;
import org.libprunus.ai.outcome.SearchAction;
import org.libprunus.ai.outcome.SearchExecution;
import org.libprunus.ai.outcome.SearchIncompleteReason;
import org.libprunus.ai.outcome.ToolChoice;
import org.libprunus.ai.protocol.SingleCallDecoder.Invocation;
import org.libprunus.ai.request.SearchRequest;
import org.libprunus.ai.request.SummarySelection;
import org.libprunus.ai.request.ToolOffer;
import org.libprunus.ai.request.ToolSelectionMode;
import org.libprunus.ai.usage.NormalizedUsage;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.core.text.Utf8;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;

record ResponsesCompletion(
        Output output,
        NormalizedUsage usage,
        Optional<SearchExecution> searchExecution,
        List<ResponsesSearchEvidence> searches,
        List<ResponsesCitations> citations,
        Optional<String> reasoningSummary,
        List<Invocation> invocations) {
    sealed interface Output permits Answered, Selected {}

    record Answered(ExecutedAnswer answer, Optional<String> accompanyingText) implements Output {
        Answered(ExecutedAnswer answer) {
            this(answer, Optional.empty());
        }

        @Override
        public String toString() {
            return "Responses answer";
        }
    }

    record Selected(List<ToolChoice> choices, String accompanyingText) implements Output {
        Selected {
            choices = List.copyOf(choices);
        }

        @Override
        public String toString() {
            return "Responses function selection";
        }
    }

    ResponsesCompletion {
        searches = List.copyOf(searches);
        citations = List.copyOf(citations);
        invocations = List.copyOf(invocations);
    }

    static ResponsesCompletion read(
            JsonObject response,
            ResponsesRequest.Prepared prepared,
            JsonRecordReader reader,
            ResponsesUsage.SearchBilling billing,
            ResponsesSearchEvidence.Stream observed) {
        var usage = usage(response, prepared, billing);
        var execution = SearchExecution.NOT_EXECUTED;
        var searches = observed.settlement();
        var citations = new ArrayList<ResponsesCitations>();
        var route = prepared.route();
        int summaryBudget = route.constraints().transport().reception().observationBytes();
        var summary = prepared.generation().reasoning().summary() == SummarySelection.REQUEST
                        && route.plan().model().reasoning().summaries()
                        && summaryBudget > 0
                ? new StringBuilder()
                : null;
        var measured = summary == null ? null : new Utf8.Measured();
        var choices = new ArrayList<ToolChoice>();
        var invocations = new ArrayList<Invocation>();
        var itemIds = new HashSet<String>();
        var callIds = new HashSet<String>();
        var text = new StringBuilder();
        boolean refused = false;
        OutputProblem problem = null;
        if (!(member(response, "output") instanceof JsonArray items)) {
            return invalid(response, prepared, billing);
        }
        boolean incomplete = Status.of(string(response, "status")) == Status.INCOMPLETE;
        var calls = new ArrayList<org.libprunus.json.JsonValue>();
        for (int outputIndex = 0; outputIndex < items.elements().size(); outputIndex++) {
            var item = items.elements().get(outputIndex);
            var type = ItemKind.of(string(item, "type"));
            String id = string(item, "id");
            if (id == null || id.isBlank() || !itemIds.add(id) || type == null) {
                searches.reject(outputIndex, id);
                problem = OutputProblem.OUTPUT_INVALID;
                continue;
            }
            if (type != ItemKind.WEB_SEARCH_CALL || Status.of(string(item, "status")) != Status.COMPLETED) {
                searches.reject(outputIndex, id);
            }
            switch (type) {
                case REASONING -> {
                    if (summary != null
                            && Status.of(string(item, "status")) == Status.COMPLETED
                            && member(item, "summary") instanceof JsonArray entries) {
                        for (var entry : entries.elements()) {
                            var fragment = string(entry, "text");
                            if (SummaryKind.of(string(entry, "type")) != SummaryKind.TEXT
                                    || fragment == null
                                    || !(Utf8.measureWithin(fragment, summaryBudget, Objects.requireNonNull(measured))
                                            instanceof Utf8.Measured size)) {
                                summary = null;
                                break;
                            }
                            summaryBudget -= size.bytes();
                            summary.append(fragment);
                        }
                    }
                }
                case WEB_SEARCH_CALL -> {
                    if (Status.of(string(item, "status")) == Status.COMPLETED) {
                        searches.accept(outputIndex, ResponsesSearchEvidence.read(id, item));
                    } else if (execution != SearchExecution.EXECUTED) {
                        execution = SearchExecution.UNVERIFIED;
                    }
                }
                case MESSAGE -> {
                    if (Role.of(string(item, "role")) != Role.ASSISTANT
                            || !(Status.of(string(item, "status")) == Status.COMPLETED
                                    || incomplete && Status.of(string(item, "status")) == Status.INCOMPLETE)
                            || !(member(item, "content") instanceof JsonArray content)) {
                        problem = OutputProblem.OUTPUT_INVALID;
                        continue;
                    }
                    for (int index = 0; index < content.elements().size(); index++) {
                        var part = content.elements().get(index);
                        switch (PartKind.of(string(part, "type"))) {
                            case OUTPUT_TEXT -> {
                                if (!(member(part, "text") instanceof JsonString partText)) {
                                    problem = OutputProblem.OUTPUT_INVALID;
                                    continue;
                                }
                                text.append(partText.value());
                                if (!partText.value().isEmpty()
                                        && member(part, "annotations") instanceof JsonArray annotations
                                        && !annotations.elements().isEmpty()) {
                                    var identity = new AnswerContentIdentity(
                                            new ProviderResponseId(Objects.requireNonNull(string(response, "id"))),
                                            new ProviderItemId(id),
                                            index);
                                    citations.add(new ResponsesCitations(identity, partText.value(), annotations));
                                }
                            }
                            case REFUSAL -> {
                                if (member(part, "refusal") instanceof JsonString) {
                                    refused = true;
                                } else {
                                    problem = OutputProblem.OUTPUT_INVALID;
                                }
                            }
                            case null -> problem = OutputProblem.OUTPUT_INVALID;
                        }
                    }
                }
                case FUNCTION_CALL -> calls.add(item);
                case FUNCTION_CALL_OUTPUT -> problem = OutputProblem.OUTPUT_INVALID;
            }
        }
        if (!refused && !incomplete && problem == null) {
            for (var item : calls) {
                String name = string(item, "name");
                String call = string(item, "call_id");
                var function = name == null ? null : prepared.functions().get(name);
                var status = member(item, "status");
                if ((status != null
                                && !(status instanceof JsonString reported
                                        && Status.of(reported.value()) == Status.COMPLETED))
                        || member(item, "namespace") != null
                        || name == null
                        || !(member(item, "arguments") instanceof JsonString raw)
                        || call == null
                        || call.isBlank()
                        || !callIds.add(call)) {
                    problem = OutputProblem.TOOL_SELECTION_INVALID;
                    continue;
                }
                if (call.length() > PROFILE.identifierLength()) {
                    problem = RuleRefusal.refused(
                            RefusalRule.UTF16_LENGTH_LIMIT, "provider call id", OutputProblem.TOOL_SELECTION_INVALID);
                    continue;
                }
                var identifier = new ProviderCallId(call);
                var arguments = ResponsesMemberAnswer.parse(raw.value(), reader);
                var object = ResponsesArguments.read(function, arguments);
                if (function == null || object == null) {
                    invocations.add(new Invocation.Rejected(
                            identifier,
                            name,
                            raw,
                            function == null ? Invocation.Problem.UNDECLARED : Invocation.Problem.INVALID_ARGUMENTS));
                } else {
                    var choice = new ToolChoice(function.reference(), identifier, object);
                    choices.add(choice);
                    invocations.add(new Invocation.Accepted(choice));
                }
            }
        }
        Output outcome;
        List<Invocation> ordered = List.of();
        if (refused) {
            outcome = new Answered(new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL));
        } else if (incomplete) {
            outcome = new Answered(
                    new ExecutedAnswer.Invalid(OutputProblem.INCOMPLETE),
                    text.isEmpty() ? Optional.empty() : Optional.of(text.toString()));
        } else if (problem != null) {
            outcome = invalid(problem);
        } else if (!invocations.isEmpty()) {
            boolean single = prepared.generation().tools() instanceof ToolOffer.Offered offered
                    && offered.selection() == ToolSelectionMode.SINGLE;
            if (!single || invocations.size() == 1) {
                ordered = invocations;
            }
            if (choices.size() != invocations.size()) {
                problem = OutputProblem.TOOL_SELECTION_INVALID;
            }
            if (ordered.isEmpty()) {
                outcome = invalid(OutputProblem.TOOL_SELECTION_INVALID);
            } else if (problem != null) {
                outcome = new Answered(
                        new ExecutedAnswer.Invalid(problem),
                        text.isEmpty() ? Optional.empty() : Optional.of(text.toString()));
            } else {
                outcome = new Selected(choices, text.toString());
            }
        } else {
            outcome = new Answered(
                    ResponsesMemberAnswer.answer(prepared.generation().format(), text.toString(), reader));
        }
        var orderedSearches = searches.ordered();
        for (var evidence : orderedSearches) {
            if (evidence.incomplete().orElse(null) != SearchIncompleteReason.ITEM_CONFLICT
                    && !(evidence.action() instanceof SearchAction.Unknown)) {
                execution = SearchExecution.EXECUTED;
                break;
            }
            execution = SearchExecution.UNVERIFIED;
        }
        if (execution == SearchExecution.NOT_EXECUTED && (problem != null || incomplete)) {
            execution = SearchExecution.UNVERIFIED;
        }
        return new ResponsesCompletion(
                outcome,
                usage,
                prepared.generation().search() instanceof SearchRequest.Off ? Optional.empty() : Optional.of(execution),
                orderedSearches,
                switch (outcome) {
                    case Answered answered ->
                        answered.answer() instanceof ExecutedAnswer.Candidate ? citations : List.of();
                    case Selected selected -> selected.accompanyingText().isEmpty() ? List.of() : citations;
                },
                summary == null || summary.isEmpty() ? Optional.empty() : Optional.of(summary.toString()),
                ordered);
    }

    static ResponsesCompletion invalid(
            JsonObject response, ResponsesRequest.Prepared prepared, ResponsesUsage.SearchBilling billing) {
        return new ResponsesCompletion(
                invalid(OutputProblem.OUTPUT_INVALID),
                usage(response, prepared, billing),
                prepared.generation().search() instanceof SearchRequest.Off
                        ? Optional.empty()
                        : Optional.of(SearchExecution.UNVERIFIED),
                List.of(),
                List.of(),
                Optional.empty(),
                List.of());
    }

    private static NormalizedUsage usage(
            JsonObject response, ResponsesRequest.Prepared prepared, ResponsesUsage.SearchBilling billing) {
        var effective = prepared.generation().search() instanceof SearchRequest.Off
                ? ResponsesUsage.SearchBilling.OFF
                : billing == ResponsesUsage.SearchBilling.OFF ? ResponsesUsage.SearchBilling.UNVERIFIED : billing;
        return ResponsesUsage.read(response, effective);
    }

    private static Answered invalid(OutputProblem problem) {
        return new Answered(new ExecutedAnswer.Invalid(problem));
    }

    @Override
    public String toString() {
        return "Responses completion";
    }
}
