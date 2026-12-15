package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.ObjectKind;
import org.libprunus.ai.outcome.InputTokenCountOutcome;
import org.libprunus.ai.outcome.ObservationProblem;
import org.libprunus.ai.outcome.RefusalReason;
import org.libprunus.ai.protocol.InputTokenCounting;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.ai.wire.ReceiveBoundary.ReceivedRecord;
import org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

/** Reads the reply of one input-token count; only a complete count envelope or a complete invalid-request error is proven. */
final class ResponsesInputTokenCountReader implements InputTokenCounting.Reader {
    private static final int COUNTED_STATUS = 200;
    private static final int FIRST_ERROR_STATUS = 400;
    private static final int INVALID_REQUEST_STATUS = FIRST_ERROR_STATUS;
    private static final String MEDIA_TYPE = "application/json";

    private enum Stage {
        AWAITING_HEAD,
        AWAITING_BODY,
        READ,
        INVALID
    }

    private final JsonRecordReader reader;
    private Stage stage = Stage.AWAITING_HEAD;
    private int status;
    private @Nullable JsonValue body;

    ResponsesInputTokenCountReader(ReceptionLimits limits) {
        reader = JsonRecordReader.open(limits);
    }

    @Override
    public RecordDisposition head(TransportExchange.ResponseHead head) {
        if (stage != Stage.AWAITING_HEAD
                || !ResponsesJson.hasContentType(head.headers(), MEDIA_TYPE)
                || head.status() != COUNTED_STATUS && head.status() < FIRST_ERROR_STATUS) {
            stage = Stage.INVALID;
            return RecordDisposition.STOP;
        }
        status = head.status();
        stage = Stage.AWAITING_BODY;
        return RecordDisposition.ACCEPT;
    }

    @Override
    public RecordDisposition record(ReceivedRecord record) {
        if (stage != Stage.AWAITING_BODY) {
            stage = Stage.INVALID;
            return RecordDisposition.STOP;
        }
        var parsed = reader.read(record.data(), ResponsesRecord::data);
        if (parsed instanceof JsonRecordReader.Result.Accepted<JsonValue> accepted) {
            body = accepted.value();
            stage = Stage.READ;
            return RecordDisposition.ACCEPT;
        }
        stage = Stage.INVALID;
        return parsed instanceof JsonRecordReader.Result.Rejected<JsonValue> rejected
                        && rejected.problem() == JsonRecordReader.Problem.RESPONSE_INVALID
                ? RecordDisposition.INVALID
                : RecordDisposition.STOP;
    }

    @Override
    public InputTokenCounting.Decoded finish(OriginalAttempt original, TransportExchange.Received received) {
        var uncertain = new InputTokenCountOutcome.Uncertain();
        if (stage != Stage.READ || received.evidence().status().orElse(0) != status) {
            return new InputTokenCounting.Decoded(uncertain, Optional.empty(), unprovenProblems());
        }
        if (status == COUNTED_STATUS) {
            var counted = counted(body);
            return counted == null
                    ? new InputTokenCounting.Decoded(uncertain, Optional.empty(), unprovenProblems())
                    : new InputTokenCounting.Decoded(
                            new InputTokenCountOutcome.Counted(counted), Optional.empty(), Set.of());
        }
        var error = member(body, "error");
        var providerCode = Optional.ofNullable(string(error, "code"));
        if (status == INVALID_REQUEST_STATUS && complete(error)) {
            return new InputTokenCounting.Decoded(
                    new InputTokenCountOutcome.Refused(RefusalReason.INVALID_REQUEST), providerCode, Set.of());
        }
        return new InputTokenCounting.Decoded(uncertain, providerCode, Set.of());
    }

    private Set<ObservationProblem> unprovenProblems() {
        return status == COUNTED_STATUS ? Set.of(ObservationProblem.RESPONSE_INVALID) : Set.of();
    }

    private static @Nullable JsonNumber counted(@Nullable JsonValue envelope) {
        return ObjectKind.of(string(envelope, "object")) == ObjectKind.INPUT_TOKEN_COUNT
                        && member(envelope, "input_tokens") instanceof JsonNumber number
                        && InputTokenCounting.isInteger(number)
                ? number
                : null;
    }

    private static boolean complete(@Nullable JsonValue error) {
        return error instanceof JsonObject
                && string(error, "type") != null
                && string(error, "message") != null
                && nullableText(member(error, "code"))
                && nullableText(member(error, "param"));
    }

    private static boolean nullableText(@Nullable JsonValue value) {
        return value instanceof JsonString || value == JsonNull.NULL;
    }
}
