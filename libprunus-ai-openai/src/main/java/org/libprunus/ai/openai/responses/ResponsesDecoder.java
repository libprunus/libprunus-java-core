package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.ProviderItemId;
import org.libprunus.ai.identity.ProviderResponseId;
import org.libprunus.ai.openai.responses.ResponsesUsage.SearchBilling;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.IncompleteReason;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.ItemKind;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.ObjectKind;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.Status;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.ReportedUrl;
import org.libprunus.ai.outcome.RetryAfter;
import org.libprunus.ai.outcome.SearchIdentity;
import org.libprunus.ai.outcome.SearchObservation;
import org.libprunus.ai.protocol.CompiledBlockProjection;
import org.libprunus.ai.protocol.DecodingExchange;
import org.libprunus.ai.protocol.SingleCallDecoder;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.ai.wire.ReceiveBoundary.ReceivedRecord;
import org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;

class ResponsesDecoder implements SingleCallDecoder {
    private enum Stage {
        AWAITING_HEAD,
        RECEIVING,
        REJECTED,
        TERMINAL,
        INVALID,
        INVALID_RESPONSE
    }

    private final DecodingExchange exchange;
    private final Delivery delivery;
    private final CompiledBlockProjection projection;
    private final String remoteModel;
    private final SearchBilling searchBilling;
    private final ReceptionLimits reception;
    private final JsonRecordReader reader;
    private final Map<Long, byte[]> sequences = new HashMap<>();
    private final ResponsesSearchEvidence.Stream observedSearches = new ResponsesSearchEvidence.Stream();
    private final ResponsesPreview preview = new ResponsesPreview();
    private Stage stage = Stage.AWAITING_HEAD;
    private @Nullable String responseId;
    private @Nullable JsonObject terminal;
    private Optional<Bytes> outputBytes = Optional.empty();
    private @Nullable JsonObject rejection;
    private int headStatus;
    private Optional<RetryAfter> retryAfter = Optional.empty();
    private int retainedSearchBytes;
    private Optional<Consumer<String>> textOut = Optional.empty();
    private Optional<ObjIntConsumer<SearchObservation>> searchOut = Optional.empty();
    private Runnable previewStopper = () -> {};

    ResponsesDecoder(
            DecodingExchange exchange,
            CompiledBlockProjection projection,
            String remoteModel,
            SearchBilling searchBilling) {
        this.exchange = exchange;
        this.delivery = exchange.route().delivery();
        this.projection = projection;
        this.remoteModel = remoteModel;
        this.searchBilling = searchBilling;
        this.reception = exchange.reception();
        reader = JsonRecordReader.open(reception);
    }

    @Override
    public RecordDisposition head(TransportExchange.ResponseHead head) {
        String expected = switch (delivery) {
            case SINGLE -> "application/json";
            case STREAM -> "text/event-stream";
            case BATCH -> throw new IllegalArgumentException("Unsupported Responses delivery");
        };
        boolean accepted = head.status() == 200;
        if (!accepted) {
            expected = "application/json";
        }
        if (!ResponsesJson.hasContentType(head.headers(), expected)
                || stage != Stage.AWAITING_HEAD
                || !accepted && head.status() < 400) {
            invalidate();
            return RecordDisposition.STOP;
        }
        headStatus = head.status();
        if (accepted) {
            stage = Stage.RECEIVING;
        } else {
            stage = Stage.REJECTED;
            retryAfter = head.retryAfter();
        }
        return RecordDisposition.ACCEPT;
    }

    @Override
    public ReceiveBoundary.Format framing(TransportExchange.ResponseHead head, ReceiveBoundary.Format requested) {
        return stage == Stage.REJECTED ? ReceiveBoundary.Format.JSON : requested;
    }

    @Override
    public RecordDisposition record(ReceivedRecord record) {
        if (stage == Stage.REJECTED) {
            readRejection(record.data());
        } else {
            accept(
                    record.data(),
                    record.eventName(),
                    textOut,
                    searchBridge(record.data().size()));
        }
        return switch (stage) {
            case AWAITING_HEAD, RECEIVING, REJECTED, TERMINAL -> RecordDisposition.ACCEPT;
            case INVALID -> RecordDisposition.STOP;
            case INVALID_RESPONSE -> RecordDisposition.INVALID;
        };
    }

    private Optional<BiConsumer<SearchIdentity, ResponsesSearchEvidence>> searchBridge(int recordBytes) {
        return searchOut.map(out -> (identity, evidence) -> out.accept(evidence.observe(identity), recordBytes));
    }

    private void readRejection(Bytes record) {
        var parsed = reader.read(record, ResponsesRecord::envelope);
        if (rejection == null
                && parsed instanceof JsonRecordReader.Result.Accepted<JsonValue> accepted
                && accepted.value() instanceof JsonObject root) {
            rejection = root;
        } else {
            rejectRead(parsed);
        }
    }

    /** Refused: a record without the receive boundary's admission and event name is never decoded. */
    @Override
    public void acceptRecord(Bytes record) {
        invalidate();
    }

    private void accept(
            Bytes record,
            Optional<String> eventName,
            Optional<Consumer<String>> scan,
            Optional<BiConsumer<SearchIdentity, ResponsesSearchEvidence>> evidence) {
        if (stage == Stage.INVALID
                || stage == Stage.INVALID_RESPONSE
                || stage == Stage.AWAITING_HEAD
                || stage == Stage.REJECTED) {
            invalidate();
            return;
        }
        var parsed = reader.read(record, ResponsesRecord::envelope);
        if (!(parsed instanceof JsonRecordReader.Result.Accepted<JsonValue> accepted)
                || !(accepted.value() instanceof JsonObject root)) {
            rejectRead(parsed);
            return;
        }
        var before = stage;
        switch (delivery) {
            case SINGLE -> terminal(root, Status.of(string(root, "status")));
            case STREAM -> event(root, record, eventName, scan, evidence);
            case BATCH -> invalidate();
        }
        if (before == Stage.RECEIVING && stage == Stage.TERMINAL && terminal != null) {
            outputBytes = ResponsesSequence.output(record, root, terminal);
        }
        stopPreviewOnce();
    }

    private void event(
            JsonObject root,
            Bytes record,
            Optional<String> eventName,
            Optional<Consumer<String>> scan,
            Optional<BiConsumer<SearchIdentity, ResponsesSearchEvidence>> evidence) {
        String typeSpelling = string(root, "type");
        if (typeSpelling == null || eventName.isPresent() && !eventName.get().equals(typeSpelling)) {
            invalidate();
            return;
        }
        var type = ResponsesEventType.of(typeSpelling);
        long sequence = ResponsesPreview.index(root, "sequence_number");
        if (sequence < 0) {
            invalidate();
            return;
        }
        byte[] fingerprint = digest(record);
        var previous = sequences.putIfAbsent(sequence, fingerprint);
        if (previous != null) {
            if (!Arrays.equals(previous, fingerprint)) {
                preview.stop();
                if (stage == Stage.TERMINAL
                        || type == ResponsesEventType.COMPLETED
                        || type == ResponsesEventType.INCOMPLETE) {
                    invalidate();
                }
            }
            return;
        }
        if (stage == Stage.TERMINAL) {
            invalidate();
            return;
        }
        String eventResponse = string(root, "response_id");
        if (eventResponse != null && !eventResponse.equals(responseId)) {
            invalidate();
            return;
        }
        switch (type) {
            case CREATED, IN_PROGRESS -> {
                if (!(member(root, "response") instanceof JsonObject response)
                        || Status.of(string(response, "status")) != Status.IN_PROGRESS
                        || !bind(response)) {
                    invalidate();
                }
            }
            case COMPLETED -> terminalEvent(root, Status.COMPLETED);
            case INCOMPLETE -> terminalEvent(root, Status.INCOMPLETE);
            case OUTPUT_ITEM_DONE -> {
                var item = member(root, "item");
                String id = string(item, "id");
                long index = ResponsesPreview.index(root, "output_index");
                if (responseId != null
                        && id != null
                        && item != null
                        && ItemKind.of(string(item, "type")) == ItemKind.WEB_SEARCH_CALL
                        && Status.of(string(item, "status")) == Status.COMPLETED
                        && index >= 0) {
                    if (id.isBlank()
                            || id.length() > ConstructionBounds.PROFILE.identifierLength()
                            || record.size() > reception.observationBytes() - retainedSearchBytes) {
                        return;
                    }
                    var identity = new SearchIdentity(new ProviderResponseId(responseId), new ProviderItemId(id));
                    var revised = observedSearches.record(identity, index, item);
                    if (revised.isPresent()) {
                        retainedSearchBytes += record.size();
                        if (evidence.isPresent()) evidence.get().accept(identity, revised.orElseThrow());
                    }
                }
            }
            case FAILED, ERROR -> invalidate();
            case OUTPUT_ITEM_ADDED,
                    CONTENT_PART_ADDED,
                    CONTENT_PART_DONE,
                    OUTPUT_TEXT_DELTA,
                    OUTPUT_TEXT_DONE,
                    UNKNOWN -> {}
            // An explicit null case makes the enum switch statement exhaustive.
            case null -> throw new NullPointerException();
        }
        if (stage == Stage.RECEIVING && scan.isPresent()) {
            preview.accept(root, sequence, type, scan.get());
        }
    }

    private void terminalEvent(JsonObject event, Status expected) {
        if (member(event, "response") instanceof JsonObject response
                && Status.of(string(response, "status")) == expected) {
            terminal(response, expected);
        } else {
            invalidate();
        }
    }

    private static byte[] digest(Bytes bytes) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(bytes.asReadOnlyBuffer());
            return digest.digest();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private boolean bind(JsonObject response) {
        String id = string(response, "id");
        if (ObjectKind.of(string(response, "object")) != ObjectKind.RESPONSE
                || !remoteModel.equals(string(response, "model"))
                || id == null
                || id.isBlank()
                || id.length() > ConstructionBounds.PROFILE.identifierLength()
                || responseId != null && !responseId.equals(id)) {
            return false;
        }
        responseId = id;
        return true;
    }

    private void terminal(JsonObject response, @Nullable Status status) {
        if (stage != Stage.RECEIVING
                || status == null
                || !bind(response)
                || !(member(response, "output") instanceof JsonArray)
                || member(response, "error") != null && member(response, "error") != JsonNull.NULL) {
            invalidate();
            return;
        }
        switch (status) {
            case COMPLETED -> {
                var details = member(response, "incomplete_details");
                if (details != null && details != JsonNull.NULL) {
                    invalidate();
                    return;
                }
            }
            case INCOMPLETE -> {
                var reason = string(member(response, "incomplete_details"), "reason");
                if (IncompleteReason.of(reason) == null) {
                    invalidate();
                    return;
                }
            }
            case IN_PROGRESS -> {
                invalidate();
                return;
            }
        }
        stage = Stage.TERMINAL;
        terminal = response;
    }

    @Override
    public Decoded finish(
            OriginalAttempt original,
            TransportExchange.Received received,
            SingleCallProjection.Encoding.Encoded encoding,
            Predicate<ReportedUrl.Value> citationDestination,
            OriginalObservations observations) {
        if (!(encoding instanceof ResponsesRequest.Prepared prepared) || !owns(original, received, prepared)) {
            return unsettled(original, observations);
        }
        var completion =
                stage == Stage.TERMINAL && received.evidence().status().orElse(0) == 200 ? complete(prepared) : null;
        var decoded = switch (stage) {
            case TERMINAL ->
                completion != null
                        ? ResponsesSettlement.settle(
                                original,
                                prepared,
                                completion,
                                Objects.requireNonNull(terminal),
                                outputBytes.flatMap(bytes -> ResponsesTurn.retain(
                                        prepared,
                                        completion,
                                        (JsonArray) Objects.requireNonNull(member(terminal, "output")),
                                        bytes)),
                                citationDestination,
                                reader,
                                observations)
                        : unsettled(original, observations);
            case REJECTED -> {
                var outcome = received.evidence().status().orElse(0) == headStatus
                        ? ResponsesRejection.read(headStatus, rejection, retryAfter, original.exchange(), observations)
                        : Optional.<CallOutcome>empty();
                yield outcome.isEmpty()
                        ? unsettled(original, observations)
                        : new Decoded(original.exchange(), outcome.get(), Optional.empty());
            }
            case AWAITING_HEAD, RECEIVING, INVALID, INVALID_RESPONSE -> unsettled(original, observations);
        };
        if (terminal == null
                || !(member(terminal, "output") instanceof JsonArray output)
                || decoded.outcome() instanceof CallOutcome.Uncertain) {
            return decoded;
        }
        if (completion != null && !completion.invocations().isEmpty()) {
            var reply = new Reply(End.TOOL_CALLS, output.elements(), completion.invocations());
            return decoded.withReply(reply);
        }
        var end = switch (decoded.outcome()) {
            case CallOutcome.ToolCalls ignored -> End.TOOL_CALLS;
            case CallOutcome.Answered answer
            when answer.answer() instanceof org.libprunus.ai.outcome.ExecutedAnswer.Refusal -> End.REFUSED;
            case CallOutcome.Answered answer
            when answer.answer() instanceof org.libprunus.ai.outcome.ExecutedAnswer.Candidate -> End.DONE;
            default ->
                switch (IncompleteReason.of(string(member(terminal, "incomplete_details"), "reason"))) {
                    case MAX_OUTPUT_TOKENS -> End.LENGTH;
                    case CONTENT_FILTER -> End.FILTERED;
                    case null -> End.FAILED;
                };
        };
        return decoded.withReply(new Reply(end, output.elements(), List.of()));
    }

    private Decoded unsettled(OriginalAttempt original, OriginalObservations observations) {
        var searches = observedSearches.facts();
        if (!searches.isEmpty()) {
            observations.facts().search(searches);
        }
        return new Decoded(original.exchange(), observations.uncertain(), Optional.empty());
    }

    void observe(
            Optional<Consumer<String>> text, Runnable stopPreview, Optional<ObjIntConsumer<SearchObservation>> search) {
        textOut = text;
        previewStopper = stopPreview;
        searchOut = search;
    }

    OriginalObservations.Partial partial() {
        return new OriginalObservations.Partial(exchange.exchange(), observedSearches.facts(), Optional.empty());
    }

    private ResponsesCompletion complete(ResponsesRequest.Prepared prepared) {
        var response = Objects.requireNonNull(terminal);
        try {
            return ResponsesCompletion.read(response, prepared, reader, searchBilling, observedSearches);
        } catch (IllegalArgumentException malformed) {
            return ResponsesCompletion.invalid(response, prepared, searchBilling);
        }
    }

    private boolean owns(
            OriginalAttempt original, TransportExchange.Received received, ResponsesRequest.Prepared prepared) {
        return exchange.exchange().equals(received.exchange())
                && exchange.exchange().equals(original.exchange())
                && exchange.route().equals(original.route())
                && exchange.destination().equals(original.destination())
                && original.request() == prepared.request()
                && original.notAfter().equals(received.notAfter())
                && exchange.route().equals(prepared.route().operation())
                && prepared.route().plan().projection(exchange.route()) == projection
                && received.executeEntered()
                && received.belongsTo(original)
                && received.handoff() instanceof HandoffEvidence.Proven proof
                && exchange.exchange().equals(proof.exchange())
                && received.evidence().problems().isEmpty()
                && received.receiveStop().orElse(null) == TransportExchange.ReceiveStop.VERIFIED_EOF;
    }

    private void rejectRead(JsonRecordReader.Result<JsonValue> parsed) {
        boolean responseInvalid = parsed instanceof JsonRecordReader.Result.Rejected<JsonValue> rejected
                && rejected.problem() == JsonRecordReader.Problem.RESPONSE_INVALID;
        invalidate(responseInvalid ? Stage.INVALID_RESPONSE : Stage.INVALID);
    }

    private void stopPreviewOnce() {
        if (preview.interrupted()) {
            var stopper = previewStopper;
            previewStopper = () -> {};
            stopper.run();
        }
    }

    private void invalidate() {
        invalidate(Stage.INVALID);
    }

    private void invalidate(Stage cause) {
        stage = cause;
        terminal = null;
        outputBytes = Optional.empty();
        rejection = null;
        sequences.clear();
        preview.stop();
        stopPreviewOnce();
    }
}
