package org.libprunus.ai.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.libprunus.ai.protocol.SingleCallDecoder;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.core.bytes.Bytes;

final class ResponseCapturing implements TransportExchange.ResponseSink {
    private final SingleCallDecoder decoder;
    private final List<Bytes> records = new ArrayList<>();
    private final long budget;
    private long recordedBytes;

    ResponseCapturing(SingleCallDecoder decoder, long budget) {
        this.budget = budget;
        this.decoder = decoder;
    }

    @Override
    public ReceiveBoundary.RecordDisposition head(TransportExchange.ResponseHead head) {
        return decoder.head(head);
    }

    @Override
    public ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord record) {
        var disposition = decoder.record(record);
        if (disposition == ReceiveBoundary.RecordDisposition.ACCEPT) {
            synchronized (this) {
                int size = record.data().size();
                if (size <= budget - recordedBytes) {
                    records.add(record.data());
                } else if (recordedBytes <= budget) {
                    records.clear();
                }
                recordedBytes += size;
            }
        }
        return disposition;
    }

    @Override
    public ReceiveBoundary.Format framing(TransportExchange.ResponseHead head, ReceiveBoundary.Format requested) {
        return decoder.framing(head, requested);
    }

    synchronized CallResult.ResponseCapture capture(Optional<TransportExchange.Result> ledger) {
        var stop = ledger.flatMap(TransportExchange.Result::receiveStop);
        if (recordedBytes > budget) {
            return new CallResult.ResponseCapture(
                    CallResult.State.TOO_LONG,
                    List.of(),
                    OptionalLong.of(recordedBytes),
                    stop.orElse(null) == TransportExchange.ReceiveStop.VERIFIED_EOF
                            ? CallResult.Measurement.EXACT
                            : CallResult.Measurement.LOWER_BOUND);
        }
        long admitted =
                ledger.map(TransportExchange.Result::decodedBytesAdmitted).orElse(0L);
        if (stop.orElse(null) == TransportExchange.ReceiveStop.BUDGET_STOP) {
            return new CallResult.ResponseCapture(
                    CallResult.State.TOO_LONG,
                    List.of(),
                    OptionalLong.of(admitted),
                    CallResult.Measurement.LOWER_BOUND);
        }
        if (stop.orElse(null) == TransportExchange.ReceiveStop.VERIFIED_EOF) {
            return new CallResult.ResponseCapture(
                    CallResult.State.COMPLETE, records, OptionalLong.of(recordedBytes), CallResult.Measurement.EXACT);
        }
        if (!records.isEmpty()) {
            return new CallResult.ResponseCapture(
                    CallResult.State.PARTIAL,
                    records,
                    OptionalLong.of(recordedBytes),
                    CallResult.Measurement.LOWER_BOUND);
        }
        if (admitted > 0) {
            return new CallResult.ResponseCapture(
                    CallResult.State.NOT_RETAINED,
                    List.of(),
                    OptionalLong.of(admitted),
                    CallResult.Measurement.LOWER_BOUND);
        }
        return new CallResult.ResponseCapture(
                CallResult.State.NOT_SUPPLIED, List.of(), OptionalLong.empty(), CallResult.Measurement.UNKNOWN);
    }
}
