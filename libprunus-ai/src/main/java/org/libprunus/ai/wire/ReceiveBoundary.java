package org.libprunus.ai.wire;

import static org.libprunus.ai.construction.Validation.WIRE;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;

@NotApi
public final class ReceiveBoundary {

    private static final byte[] CARRIAGE_RETURN = {'\r'};
    private static final byte[] UTF8_BOM = {(byte) 0xef, (byte) 0xbb, (byte) 0xbf};

    @NotApi
    public enum Format {
        JSON,
        SSE,
        JSONL
    }

    @NotApi
    public enum State {
        OPEN,
        ENDED,
        RECEIVE_LIMIT,
        RESPONSE_INVALID,
        STOPPED
    }

    private enum Phase {
        READING(State.OPEN),
        AWAITING_CAPACITY(State.OPEN),
        ENDED(State.ENDED),
        RECEIVE_LIMIT(State.RECEIVE_LIMIT),
        RESPONSE_INVALID(State.RESPONSE_INVALID),
        STOPPED(State.STOPPED);

        private final State state;

        Phase(State state) {
            this.state = state;
        }
    }

    @NotApi
    public enum RecordDisposition {
        ACCEPT,
        STOP,
        INVALID
    }

    @NotApi
    public static final class ReceivedRecord {

        private final Bytes data;
        private final Optional<String> eventName;

        private ReceivedRecord(Bytes data, Optional<String> eventName) {
            this.data = data;
            this.eventName = eventName;
        }

        public Bytes data() {
            return data;
        }

        public Optional<String> eventName() {
            return eventName;
        }
    }

    sealed interface Framing permits JsonFraming, SseEvent {}

    private enum JsonFraming implements Framing {
        JSON,
        JSONL
    }

    private final Framing framing;
    private final int recordBytes;
    private final ReceptionLimits limits;
    private final Function<ReceivedRecord, RecordDisposition> records;
    private @Nullable BytesBuilder record;
    private long wireRemaining;
    private boolean wireOverflowObserved;
    private long decodedRemaining;
    private int recordsRemaining;
    private int sseBomBytes;
    private boolean lineHasBytes;
    private boolean pendingCarriageReturn;

    public enum Limit {
        WIRE_BYTES("wire bytes"),
        DECODED_BYTES("decoded bytes"),
        RECORD_BYTES("record bytes"),
        RECORD_COUNT("record count"),
        FRAMING("SSE framing"),
        HEADERS("headers"),
        PARSER("response parser");

        private final String subject;

        Limit(String subject) {
            this.subject = subject;
        }
    }

    private @Nullable Limit limit;

    public Optional<Limit> limit() {
        return Optional.ofNullable(limit);
    }

    private Phase phase = Phase.READING;

    private ReceiveBoundary(
            Format format, ReceptionLimits limits, Function<ReceivedRecord, RecordDisposition> records) {
        BuilderLifecycle.require(format, "receive format", WIRE);
        this.records = BuilderLifecycle.require(records, "receive record consumer", WIRE);
        BuilderLifecycle.require(limits, "receive limits", WIRE);
        this.limits = limits;
        recordBytes = limits.recordBytes();
        wireRemaining = limits.wireBytes();
        decodedRemaining = limits.decodedBytes();
        recordsRemaining = limits.records();
        framing = switch (format) {
            case JSON -> JsonFraming.JSON;
            case JSONL -> JsonFraming.JSONL;
            case SSE -> new SseEvent(recordBytes);
        };
    }

    public static ReceiveBoundary open(
            Format format, ReceptionLimits limits, Function<ReceivedRecord, RecordDisposition> records) {
        return new ReceiveBoundary(format, limits, records);
    }

    public State state() {
        return phase.state;
    }

    public long wireBytesAdmitted() {
        return limits.wireBytes() - wireRemaining;
    }

    public long decodedBytesAdmitted() {
        return limits.decodedBytes() - decodedRemaining;
    }

    long retainedDecodedBytes() {
        return switch (framing) {
            case JsonFraming _ -> (record == null ? 0L : record.size()) + (pendingCarriageReturn ? 1 : 0);
            case SseEvent event -> event.retainedBytes();
        };
    }

    public int recordsAdmitted() {
        return limits.records() - recordsRemaining;
    }

    public int identityReadAllowance(int maximum) {
        if (phase != Phase.READING) {
            return 0;
        }
        long remaining = Math.min(wireRemaining, decodedRemaining);
        return remaining < maximum ? (int) remaining + 1 : maximum;
    }

    public void acceptWire(ByteBuffer bytes, Consumer<ByteBuffer> decode) {
        if (phase != Phase.READING || !bytes.hasRemaining()) {
            return;
        }
        int allowed = (int) Math.min(wireRemaining, bytes.remaining());
        boolean exceeds = allowed < bytes.remaining();
        wireRemaining -= allowed;
        try {
            if (allowed > 0) {
                ByteBuffer prefix = bytes.slice(bytes.position(), allowed).asReadOnlyBuffer();
                bytes.position(bytes.position() + allowed);
                decode.accept(prefix);
            }
        } catch (RuntimeException | Error failure) {
            stop();
            throw failure;
        } finally {
            if (exceeds) {
                wireOverflowObserved = true;
                refuse(Limit.WIRE_BYTES);
            }
        }
    }

    public void acceptDecoded(ByteBuffer bytes) {
        acceptInput(bytes, Long.MAX_VALUE, false);
    }

    /** For identity coding, a paused suffix stays in the transport buffer and is charged only on resumption. */
    public void acceptIdentity(ByteBuffer bytes, long maximumRetainedBytes) {
        WIRE.requireNonnegative(maximumRetainedBytes, "response buffer bytes");
        acceptInput(bytes, maximumRetainedBytes, true);
    }

    private void acceptInput(ByteBuffer bytes, long maximumRetainedBytes, boolean identity) {
        if (phase == Phase.AWAITING_CAPACITY && bytes.hasRemaining()) {
            phase = Phase.READING;
        }
        while (phase == Phase.READING && bytes.hasRemaining()) {
            long remaining = identity ? Math.min(wireRemaining, decodedRemaining) : decodedRemaining;
            if (remaining == 0) {
                refuse(decodedRemaining == 0 ? Limit.DECODED_BYTES : Limit.WIRE_BYTES);
                return;
            }
            int count = (int) Math.min(remaining, bytes.remaining());
            if (maximumRetainedBytes != Long.MAX_VALUE) {
                // Delivered records leave the framing buffer. The sink owns its separate capture budget.
                long room = maximumRetainedBytes - retainedDecodedBytes();
                if (room <= 0) {
                    if (requiresRetention(bytes.get(bytes.position()))) {
                        phase = Phase.AWAITING_CAPACITY;
                        return;
                    }
                    count = 1;
                } else {
                    count = (int) Math.min(room, count);
                }
            }
            if (identity) {
                wireRemaining -= count;
            }
            decodedRemaining -= count;
            frame(bytes, bytes.position() + count);
        }
    }

    public void refuseStagedOverflow() {
        if (phase == Phase.AWAITING_CAPACITY) phase = Phase.READING;
        refuse(decodedRemaining <= wireRemaining ? Limit.DECODED_BYTES : Limit.WIRE_BYTES);
    }

    private boolean requiresRetention(byte next) {
        return switch (framing) {
            case JsonFraming json ->
                switch (json) {
                    case JSON -> true;
                    case JSONL -> next != '\n';
                };
            case SseEvent event ->
                recordsRemaining > 0 && !(pendingCarriageReturn && next == '\n') && event.requiresRetention(next);
        };
    }

    private void frame(ByteBuffer bytes, int end) {
        switch (framing) {
            case JsonFraming json -> {
                switch (json) {
                    case JSON -> appendRecord(bytes, end);
                    case JSONL -> acceptLines(bytes, end, false);
                }
            }
            case SseEvent event -> {
                if (sseBomBytes < UTF8_BOM.length) {
                    consumeSseBom(bytes, end, event);
                }
                acceptLines(bytes, end, true);
            }
        }
    }

    private void consumeSseBom(ByteBuffer bytes, int end, SseEvent event) {
        while (bytes.position() < end && sseBomBytes < UTF8_BOM.length) {
            if (bytes.get(bytes.position()) != UTF8_BOM[sseBomBytes]) {
                if (sseBomBytes != 0) {
                    lineHasBytes = true;
                    event.ignoreLine();
                }
                sseBomBytes = UTF8_BOM.length;
                return;
            }
            bytes.get();
            sseBomBytes++;
        }
    }

    /** Discards a partial record when reception is cancelled or the connection ends without verified EOF. */
    void stop() {
        if (state() == State.OPEN) {
            terminate(Phase.STOPPED);
        }
    }

    /** Completes clean EOF only after a suffix awaiting capacity has been consumed. */
    public void finish() {
        if (phase != Phase.READING) {
            return;
        }
        if (wireOverflowObserved) {
            refuse(Limit.WIRE_BYTES);
            return;
        }
        boolean hasTail = switch (framing) {
            case JsonFraming json ->
                switch (json) {
                    case JSON -> record != null;
                    case JSONL -> lineHasBytes;
                };
            case SseEvent _ -> false;
        };
        if (!hasTail) {
            terminate(Phase.ENDED);
            return;
        }
        if (pendingCarriageReturn) {
            appendCarriageReturn();
        }
        if (phase == Phase.READING && takeRecord()) {
            Bytes payload = sealRecord();
            deliver(payload, Optional.empty());
            if (phase == Phase.READING) {
                terminate(Phase.ENDED);
            }
        }
    }

    private void acceptLines(ByteBuffer bytes, int end, boolean serverSentEvents) {
        while (bytes.position() < end && phase == Phase.READING) {
            byte next = bytes.get(bytes.position());
            if (pendingCarriageReturn) {
                pendingCarriageReturn = false;
                if (next == '\n') {
                    bytes.get();
                    if (!serverSentEvents) {
                        endLine();
                    }
                    continue;
                }
                if (!serverSentEvents) {
                    appendCarriageReturn();
                    if (phase != Phase.READING) {
                        return;
                    }
                }
            }
            if (next == '\r' || next == '\n') {
                bytes.get();
                pendingCarriageReturn = next == '\r';
                if (!pendingCarriageReturn || serverSentEvents) {
                    endLine();
                } else {
                    lineHasBytes = true;
                }
                continue;
            }
            int lineEnd = bytes.position() + 1;
            while (lineEnd < end && bytes.get(lineEnd) != '\n' && bytes.get(lineEnd) != '\r') {
                lineEnd++;
            }
            lineHasBytes = true;
            switch (framing) {
                case JsonFraming _ -> appendRecord(bytes, lineEnd);
                case SseEvent event -> {
                    if (recordsRemaining == 0) {
                        bytes.position(lineEnd);
                    } else if (!event.append(bytes, lineEnd)) {
                        refuse(Limit.FRAMING);
                    }
                }
            }
        }
    }

    private void appendCarriageReturn() {
        if (reservePayload(CARRIAGE_RETURN.length)) {
            recordBuffer().append(CARRIAGE_RETURN, 0, CARRIAGE_RETURN.length);
        }
    }

    private void appendRecord(ByteBuffer bytes, int end) {
        if (!reservePayload(end - bytes.position())) {
            return;
        }
        int limit = bytes.limit();
        bytes.limit(end);
        try {
            recordBuffer().append(bytes);
        } finally {
            bytes.limit(limit);
        }
    }

    private boolean reservePayload(int length) {
        int retained = record == null ? 0 : record.size();
        if (recordsRemaining == 0) {
            refuse(Limit.RECORD_COUNT);
            return false;
        }
        if (length > recordBytes - retained) {
            refuse(Limit.RECORD_BYTES);
            return false;
        }
        return true;
    }

    private BytesBuilder recordBuffer() {
        if (record == null) {
            record = BytesBuilder.withCapacityHint(0, recordBytes);
        }
        return record;
    }

    private Bytes sealRecord() {
        Bytes payload = recordBuffer().seal();
        record = null;
        return payload;
    }

    private void endLine() {
        boolean hadBytes = lineHasBytes;
        lineHasBytes = false;
        switch (framing) {
            case JsonFraming _ -> {
                if (takeRecord()) {
                    deliver(sealRecord(), Optional.empty());
                }
            }
            case SseEvent event -> {
                if (hadBytes) {
                    if (!event.endLine()) {
                        refuse(Limit.FRAMING);
                    }
                } else if (takeRecord()) {
                    Optional<String> name = event.takeEventType();
                    Bytes payload = event.takePayload();
                    if (payload != null) {
                        deliver(payload, name);
                    }
                }
            }
        }
    }

    private void deliver(Bytes payload, Optional<String> eventName) {
        try {
            switch (records.apply(new ReceivedRecord(payload, eventName))) {
                case ACCEPT -> {}
                case STOP -> terminate(Phase.STOPPED);
                case INVALID -> terminate(Phase.RESPONSE_INVALID);
            }
        } catch (RuntimeException | Error failure) {
            terminate(Phase.STOPPED);
            throw failure;
        }
    }

    private boolean takeRecord() {
        if (recordsRemaining == 0) {
            refuse(Limit.RECORD_COUNT);
            return false;
        }
        recordsRemaining--;
        return true;
    }

    private void refuse(Limit cause) {
        if (phase == Phase.READING) {
            limit = cause;
            terminate(Phase.RECEIVE_LIMIT);
            WIRE.logRefusal(RefusalRule.LIMIT_EXCEEDED, cause.subject);
        }
    }

    private void terminate(Phase terminal) {
        phase = terminal;
        record = null;
        pendingCarriageReturn = false;
        if (framing instanceof SseEvent event) {
            event.discard();
        }
    }
}
