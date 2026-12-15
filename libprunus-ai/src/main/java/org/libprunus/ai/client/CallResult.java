package org.libprunus.ai.client;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletionStage;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.protocol.SingleCallDecoder.End;
import org.libprunus.ai.protocol.SingleCallDecoder.Reply;
import org.libprunus.ai.protocol.SingleCallDecoder.VerifiedTurn;
import org.libprunus.ai.request.CallRequest;
import org.libprunus.ai.routing.FirstWriteFact;
import org.libprunus.core.bytes.Bytes;

public final class CallResult {
    private final ExchangeTrace trace;

    public ExchangeTrace exchangeTrace() {
        return trace;
    }

    final FrozenCall original;
    final Optional<VerifiedTurn> continuation;
    private final Optional<Reply> reply;
    private final OptionalLong receivedBytes;
    private final Optional<ResponseCapture> capture;
    private final ExchangeId exchange;
    private final CallOutcome outcome;
    private final HandoffEvidence handoff;
    private final CompletionStage<Optional<FirstWriteFact>> lateFirstWrite;

    CallResult(
            FrozenCall original,
            ExchangeId exchange,
            CallOutcome outcome,
            HandoffEvidence handoff,
            Optional<VerifiedTurn> continuation,
            Optional<Reply> reply,
            OptionalLong receivedBytes,
            Optional<ResponseCapture> capture,
            CompletionStage<Optional<FirstWriteFact>> lateFirstWrite,
            ExchangeTrace trace) {
        this.trace = trace;
        this.reply = reply;
        this.receivedBytes = receivedBytes;
        this.capture = capture;
        this.original = original;
        this.exchange = exchange;
        this.outcome = outcome;
        this.handoff = handoff;
        this.continuation = continuation;
        this.lateFirstWrite = lateFirstWrite;
    }

    public OptionalLong receivedBytes() {
        return receivedBytes;
    }

    /** Present only when a request was submitted; absent for a call proved unsent. */
    public Optional<ResponseCapture> capture() {
        return capture;
    }

    public Optional<Reply> reply() {
        return reply;
    }

    public Optional<CallRequest> resume() {
        if (!(handoff instanceof HandoffEvidence.Proven proof)
                || !proof.exchange().equals(exchange)) {
            return Optional.empty();
        }
        return reply.filter(value -> value.end() == End.PAUSED && !value.parts().isEmpty())
                .map(value -> original.input.request().resume(value.parts()));
    }

    public ExchangeId exchange() {
        return exchange;
    }

    public CallOutcome outcome() {
        return outcome;
    }

    public HandoffEvidence handoff() {
        return handoff;
    }

    public CompletionStage<Optional<FirstWriteFact>> lateFirstWrite() {
        return lateFirstWrite;
    }

    public enum State {
        COMPLETE,
        PARTIAL,
        TOO_LONG,
        NOT_SUPPLIED,
        NOT_RETAINED
    }

    public enum Measurement {
        EXACT,
        LOWER_BOUND,
        UNKNOWN
    }

    /**
     * The ordered complete response records of one exchange, or the proven state of the capture. Records are present
     * only for COMPLETE and PARTIAL.
     */
    public record ResponseCapture(State state, List<Bytes> records, OptionalLong length, Measurement measurement) {
        public ResponseCapture {
            records = List.copyOf(records);
        }

        @Override
        public String toString() {
            return "ResponseCapture[" + state + "]";
        }
    }
}
