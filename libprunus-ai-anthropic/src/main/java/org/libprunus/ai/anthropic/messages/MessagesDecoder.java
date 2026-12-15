package org.libprunus.ai.anthropic.messages;

import static org.libprunus.ai.anthropic.messages.MessagesJson.member;
import static org.libprunus.ai.anthropic.messages.MessagesJson.string;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.ProviderCallId;
import org.libprunus.ai.identity.ProviderItemId;
import org.libprunus.ai.identity.ProviderResponseId;
import org.libprunus.ai.outcome.Answer;
import org.libprunus.ai.outcome.AnswerCitation;
import org.libprunus.ai.outcome.AnswerContentIdentity;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.CitationTitle;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.outcome.ExecutedRefusal;
import org.libprunus.ai.outcome.ObservedProcessing;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.OutputProblem;
import org.libprunus.ai.outcome.RefusalReason;
import org.libprunus.ai.outcome.ReportedUrl;
import org.libprunus.ai.outcome.ResponseIdentity;
import org.libprunus.ai.outcome.RetryAfter;
import org.libprunus.ai.outcome.SearchCitation;
import org.libprunus.ai.outcome.SearchObservation;
import org.libprunus.ai.outcome.SearchSource;
import org.libprunus.ai.outcome.ToolChoice;
import org.libprunus.ai.protocol.DecodingExchange;
import org.libprunus.ai.protocol.SingleCallDecoder;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.ai.wire.JsonRecordReader.ProjectionFailure;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

final class MessagesDecoder implements SingleCallDecoder.Streaming {
    private enum State {
        INITIAL,
        CONTENT,
        BLOCK,
        FINAL_DELTA,
        COMPLETE,
        ERROR,
        INVALID
    }

    private final DecodingExchange exchange;
    private final JsonRecordReader reader;
    private final MessagesUsage usage = new MessagesUsage();
    private final List<JsonValue> content = new ArrayList<>();
    private final List<String> text = new ArrayList<>();
    private final MessagesSearches searches = new MessagesSearches();
    private Optional<Consumer<String>> preview = Optional.empty();
    private Optional<ObjIntConsumer<SearchObservation>> search = Optional.empty();
    private Runnable stopPreview = () -> {};
    private State state = State.INITIAL;
    private TransportExchange.@Nullable ResponseHead head;
    private @Nullable MessagesBlock block;
    private int blockBytes;
    private @Nullable ProviderResponseId identity;
    private @Nullable String stop;
    private Optional<String> error = Optional.empty();

    MessagesDecoder(DecodingExchange exchange) {
        this.exchange = exchange;
        reader = JsonRecordReader.open(exchange.reception());
    }

    @Override
    public void observe(
            Optional<Consumer<String>> textObserver,
            Runnable stopPreview,
            Optional<ObjIntConsumer<SearchObservation>> searchObserver) {
        preview = textObserver;
        this.stopPreview = stopPreview;
        search = searchObserver;
    }

    @Override
    public ReceiveBoundary.Format framing(TransportExchange.ResponseHead response, ReceiveBoundary.Format requested) {
        return response.status() == 200 ? requested : ReceiveBoundary.Format.JSON;
    }

    @Override
    public ReceiveBoundary.RecordDisposition head(TransportExchange.ResponseHead response) {
        head = response;
        return ReceiveBoundary.RecordDisposition.ACCEPT;
    }

    @Override
    public void acceptRecord(Bytes record) {
        consume(record, Optional.empty());
    }

    @Override
    public ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord record) {
        consume(record.data(), record.eventName());
        return state == State.INVALID
                ? ReceiveBoundary.RecordDisposition.INVALID
                : ReceiveBoundary.RecordDisposition.ACCEPT;
    }

    private void consume(Bytes record, Optional<String> event) {
        try {
            if (!(reader.read(record, JsonRecordReader::tree)
                            instanceof JsonRecordReader.Result.Accepted<JsonValue> accepted)
                    || !(accepted.value() instanceof JsonObject value)
                    || head == null
                    || state == State.COMPLETE
                    || state == State.INVALID
                    || state == State.ERROR) {
                throw new ProjectionFailure();
            }
            String type = string(value, "type");
            if (event.isPresent() && !event.orElseThrow().equals(type)) {
                throw new ProjectionFailure();
            }
            if ("error".equals(type) && member(value, "error") instanceof JsonObject failure) {
                error = Optional.of(string(failure, "type"));
                state = State.ERROR;
                stopPreview.run();
            } else if (exchange.route().delivery() == Delivery.STREAM) {
                event(type, value, record.size());
            } else {
                require(State.INITIAL);
                if (!"message".equals(type) || !(member(value, "content") instanceof JsonArray blocks)) {
                    throw new ProjectionFailure();
                }
                begin(value);
                for (var item : blocks.elements()) {
                    add(item, record.size());
                }
                stop = string(value, "stop_reason");
                state = State.COMPLETE;
            }
        } catch (ProjectionFailure | IllegalArgumentException failure) {
            state = State.INVALID;
            stopPreview.run();
        }
    }

    private void require(State expected) {
        if (state != expected) {
            throw new ProjectionFailure();
        }
    }

    private void begin(JsonObject message) {
        identity = new ProviderResponseId(string(message, "id"));
        usage.update(member(message, "usage"));
        state = State.CONTENT;
    }

    private void index(JsonObject value) {
        if (!(member(value, "index") instanceof JsonNumber number)
                || !Integer.toString(content.size()).equals(number.literal())) {
            throw new ProjectionFailure();
        }
    }

    private void event(String type, JsonObject value, int recordBytes) {
        switch (type) {
            case "ping" -> {}
            case "message_start" -> {
                require(State.INITIAL);
                if (!(member(value, "message") instanceof JsonObject message)) {
                    throw new ProjectionFailure();
                }
                begin(message);
            }
            case "content_block_start" -> {
                require(State.CONTENT);
                index(value);
                if (!(member(value, "content_block") instanceof JsonObject item)) {
                    throw new ProjectionFailure();
                }
                block = new MessagesBlock(item);
                blockBytes = recordBytes;
                if ("text".equals(string(item, "type")) && !text.isEmpty()) {
                    preview.ifPresent(observer -> observer.accept("\n"));
                }
                state = State.BLOCK;
            }
            case "content_block_delta" -> {
                require(State.BLOCK);
                index(value);
                if (block == null || !(member(value, "delta") instanceof JsonObject delta)) {
                    throw new ProjectionFailure();
                }
                if (recordBytes > Integer.MAX_VALUE - blockBytes) {
                    throw new ProjectionFailure();
                }
                blockBytes += recordBytes;
                block.append(delta, preview);
            }
            case "content_block_stop" -> {
                require(State.BLOCK);
                index(value);
                if (block == null) {
                    throw new ProjectionFailure();
                }
                add(block.finish(), blockBytes);
                block = null;
                state = State.CONTENT;
            }
            case "message_delta" -> {
                require(State.CONTENT);
                if (!(member(value, "delta") instanceof JsonObject delta)) {
                    throw new ProjectionFailure();
                }
                var reported = member(value, "usage");
                var reason = member(delta, "stop_reason");
                if (reason == null || reason instanceof org.libprunus.json.JsonNull) {
                    if (!(reported instanceof JsonObject)) throw new ProjectionFailure();
                } else {
                    stop = string(delta, "stop_reason");
                    state = State.FINAL_DELTA;
                }
                usage.update(reported);
            }
            case "message_stop" -> {
                require(State.FINAL_DELTA);
                state = State.COMPLETE;
            }
            default -> throw new ProjectionFailure();
        }
    }

    private void add(JsonValue item, int measuredBytes) {
        if (identity == null) {
            throw new ProjectionFailure();
        }
        content.add(item);
        switch (string(item, "type")) {
            case "text" -> text.add(string(item, "text"));
            case "server_tool_use" -> searches.request(item);
            case "web_search_tool_result" ->
                searches.result(identity, item)
                        .ifPresent(fact -> search.ifPresent(observer -> observer.accept(fact, measuredBytes)));
            default -> {}
        }
    }

    @Override
    public OriginalObservations.Partial partial() {
        return new OriginalObservations.Partial(
                exchange.exchange(), searches.observations(), Optional.of(usage.normalized()));
    }

    @Override
    public Decoded finish(
            TransportSubmission.OriginalAttempt original,
            TransportExchange.Received received,
            SingleCallProjection.Encoding.Encoded encoding,
            Predicate<ReportedUrl.Value> citationDestination,
            OriginalObservations observations) {
        var decoded = settle(original, received, encoding, citationDestination, observations);
        if (state != State.COMPLETE || stop == null || decoded.outcome() instanceof CallOutcome.Uncertain) {
            return decoded;
        }
        var end = switch (stop) {
            case "end_turn", "stop_sequence" -> End.DONE;
            case "tool_use" -> End.TOOL_CALLS;
            case "max_tokens" -> End.LENGTH;
            case "refusal" -> End.REFUSED;
            case "pause_turn" -> End.PAUSED;
            case "model_context_window_exceeded" -> End.TOO_LONG;
            default -> End.FAILED;
        };
        if (decoded.reply().isPresent()) {
            return decoded;
        }
        if (end == End.TOOL_CALLS
                || decoded.outcome() instanceof CallOutcome.Answered result
                        && result.answer() instanceof ExecutedAnswer.Invalid invalid
                        && invalid.problem() == OutputProblem.TOOL_SELECTION_INVALID) {
            end = End.FAILED;
        }
        var reply = new Reply(end, content, List.of());
        if (end == End.DONE) {
            var prepared = (MessagesRequest.Prepared) encoding;
            return new Decoded(
                    decoded.exchange(),
                    decoded.outcome(),
                    Optional.of(new MessagesHistory(prepared, reply)),
                    Optional.of(reply));
        }
        return decoded.withReply(reply);
    }

    private Decoded settle(
            TransportSubmission.OriginalAttempt original,
            TransportExchange.Received received,
            SingleCallProjection.Encoding.Encoded encoding,
            Predicate<ReportedUrl.Value> citationDestination,
            OriginalObservations observations) {
        if (head == null
                || !exchange.exchange().equals(original.exchange())
                || !received.belongsTo(original)
                || received.evidence().status().orElse(0) != head.status()
                || !exchange.destination().equals(original.destination())
                || !exchange.route().equals(original.route())
                || !received.evidence().problems().isEmpty()
                || !encoding.request().equals(original.request())
                || !(encoding instanceof MessagesRequest.Prepared prepared)) {
            return decoded(observations.uncertain());
        }
        if (state == State.ERROR && head.status() >= 400) {
            return decoded(failure(observations, head));
        }
        if (state != State.COMPLETE || head.status() != 200 || identity == null || stop == null) {
            return decoded(observations.uncertain());
        }
        var model = prepared.input().plan().model().identity();
        var facts = observations
                .facts()
                .response(new ResponseIdentity(identity, model))
                .search(searches.observations())
                .searchExecution(searches.execution());
        String answer = String.join("\n", text);
        if ("refusal".equals(stop)) {
            return answer(observations, new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL));
        }
        if ("pause_turn".equals(stop) || "model_context_window_exceeded".equals(stop) || "max_tokens".equals(stop)) {
            if (!answer.isEmpty()) {
                facts.accompanyingText(answer);
            }
            return invalid(observations, OutputProblem.INCOMPLETE);
        }
        var choices = new ArrayList<ToolChoice>();
        var invocations = new ArrayList<Invocation>();
        var identifiers = new HashSet<String>();
        for (var item : content) {
            if ("tool_use".equals(string(item, "type"))) {
                var input = member(item, "input");
                if (!(member(item, "id") instanceof JsonString id)
                        || id.value().isBlank()
                        || id.value().length() > ConstructionBounds.PROFILE.identifierLength()
                        || !identifiers.add(id.value())
                        || !(member(item, "name") instanceof JsonString name)
                        || input == null) {
                    return invalid(observations, OutputProblem.TOOL_SELECTION_INVALID);
                }
                var call = new ProviderCallId(id.value());
                var named = prepared.input().tools().stream()
                        .filter(tool -> tool.wireName().equals(name.value()))
                        .findFirst();
                if (named.isEmpty() || !(input instanceof JsonObject)) {
                    invocations.add(new Invocation.Rejected(
                            call,
                            name.value(),
                            input,
                            named.isEmpty() ? Invocation.Problem.UNDECLARED : Invocation.Problem.INVALID_ARGUMENTS));
                } else {
                    var choice = new ToolChoice(named.orElseThrow().definition().reference(), call, input);
                    choices.add(choice);
                    invocations.add(new Invocation.Accepted(choice));
                }
            }
        }
        if (!invocations.isEmpty() && "tool_use".equals(stop)) {
            boolean accepted = choices.size() == invocations.size();
            if (!answer.isEmpty()) {
                facts.accompanyingText(answer);
                if (accepted) facts.answerCitations(citations(identity, citationDestination));
            }
            var outcome = accepted
                    ? observations.toolCalls(
                            exchange.exchange(), choices, new ObservedProcessing.Unverified(), usage.normalized())
                    : observations.answered(
                            exchange.exchange(),
                            new ExecutedAnswer.Invalid(OutputProblem.TOOL_SELECTION_INVALID),
                            new ObservedProcessing.Unverified(),
                            usage.normalized());
            var reply = new Reply(End.TOOL_CALLS, content, invocations);
            return new Decoded(
                    exchange.exchange(),
                    outcome,
                    Optional.of(new MessagesHistory(prepared, reply)),
                    Optional.of(reply));
        }
        return switch (stop) {
            case "end_turn", "stop_sequence" -> {
                if (!invocations.isEmpty()) yield invalid(observations, OutputProblem.TOOL_SELECTION_INVALID);
                if (!answer.isEmpty()) facts.answerCitations(citations(identity, citationDestination));
                yield answer(observations, new ExecutedAnswer.Candidate(new Answer.Text(answer)));
            }
            default -> invalid(observations, OutputProblem.OUTPUT_INVALID);
        };
    }

    private List<AnswerCitation> citations(
            ProviderResponseId response, Predicate<ReportedUrl.Value> citationDestination) {
        var citations = new ArrayList<AnswerCitation>();
        for (int index = 0; index < content.size(); index++) {
            var block = content.get(index);
            if ("text".equals(string(block, "type"))
                    && !string(block, "text").isEmpty()
                    && member(block, "citations") instanceof JsonArray references) {
                for (var citation : references.elements()) {
                    if (member(citation, "type") instanceof JsonString kind
                            && "web_search_result_location".equals(kind.value())
                            && member(citation, "url") instanceof JsonString value
                            && !value.value().isBlank()) {
                        var url = new ReportedUrl.Value(value.value());
                        var title = member(citation, "title") instanceof JsonString label
                                ? Optional.of(new CitationTitle(label.value()))
                                : Optional.<CitationTitle>empty();
                        var source = new SearchCitation(url, title, citationDestination.test(url), Optional.empty());
                        var address = new AnswerContentIdentity(response, new ProviderItemId(response.text()), index);
                        var cited = SearchSource.Text.reported(member(citation, "cited_text"));
                        citations.add(new AnswerCitation(address, Optional.empty(), source, cited));
                    }
                }
            }
        }
        return citations;
    }

    private Decoded invalid(OriginalObservations observations, OutputProblem problem) {
        return answer(observations, new ExecutedAnswer.Invalid(problem));
    }

    private Decoded answer(OriginalObservations observations, ExecutedAnswer answer) {
        return decoded(observations.answered(
                exchange.exchange(), answer, new ObservedProcessing.Unverified(), usage.normalized()));
    }

    private Decoded decoded(CallOutcome outcome) {
        return new Decoded(exchange.exchange(), outcome, Optional.empty());
    }

    private CallOutcome failure(OriginalObservations observations, TransportExchange.ResponseHead response) {
        if (response.status() == 429 && error.filter("rate_limit_error"::equals).isPresent()) {
            return observations.turnedAway(
                    exchange.exchange(), response.retryAfter().orElseGet(RetryAfter.Missing::new), error);
        }
        var reason = switch (response.status()) {
            case 400 -> RefusalReason.INVALID_REQUEST;
            case 401 -> RefusalReason.AUTHENTICATION;
            case 403 -> RefusalReason.PERMISSION;
            case 404 -> RefusalReason.MODEL_OR_RESOURCE_UNAVAILABLE;
            case 413 -> RefusalReason.TOO_LARGE;
            default -> null;
        };
        return reason == null ? observations.uncertain() : observations.refused(exchange.exchange(), reason, error);
    }
}
