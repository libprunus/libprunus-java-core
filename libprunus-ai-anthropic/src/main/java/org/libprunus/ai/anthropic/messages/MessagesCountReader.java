package org.libprunus.ai.anthropic.messages;

import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.outcome.InputTokenCountOutcome;
import org.libprunus.ai.protocol.InputTokenCounting;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonValue;

final class MessagesCountReader implements InputTokenCounting.Reader {
    private final JsonRecordReader reader;
    private boolean accepted;
    private @Nullable JsonNumber count;

    MessagesCountReader(ReceptionLimits limits) {
        reader = JsonRecordReader.open(limits);
    }

    @Override
    public ReceiveBoundary.RecordDisposition head(TransportExchange.ResponseHead head) {
        accepted = head.status() == 200;
        return ReceiveBoundary.RecordDisposition.ACCEPT;
    }

    @Override
    public ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord record) {
        var parsed = reader.read(record.data(), JsonRecordReader::tree);
        if (accepted
                && count == null
                && parsed instanceof JsonRecordReader.Result.Accepted<JsonValue> result
                && MessagesJson.member(result.value(), "input_tokens") instanceof JsonNumber number) {
            count = number;
            return ReceiveBoundary.RecordDisposition.ACCEPT;
        }
        accepted = false;
        return ReceiveBoundary.RecordDisposition.INVALID;
    }

    @Override
    public InputTokenCounting.Decoded finish(
            TransportSubmission.OriginalAttempt original, TransportExchange.Received received) {
        JsonNumber reported = count;
        InputTokenCountOutcome.Reply outcome = accepted && reported != null && InputTokenCounting.isInteger(reported)
                ? new InputTokenCountOutcome.Counted(reported)
                : new InputTokenCountOutcome.Uncertain();
        return new InputTokenCounting.Decoded(outcome, Optional.empty(), Set.of());
    }
}
