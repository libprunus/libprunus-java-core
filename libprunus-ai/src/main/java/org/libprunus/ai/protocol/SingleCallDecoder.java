package org.libprunus.ai.protocol;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;
import java.util.function.Predicate;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.identity.ProviderCallId;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.ReportedUrl;
import org.libprunus.ai.outcome.SearchObservation;
import org.libprunus.ai.outcome.ToolChoice;
import org.libprunus.ai.request.ToolResult;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonValue;

/** One decoder instance belongs to one original exchange. */
@NotApi
public interface SingleCallDecoder extends ProtocolDecoder, TransportExchange.ResponseSink {

    @Override
    default ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord record) {
        acceptRecord(record.data());
        return ReceiveBoundary.RecordDisposition.ACCEPT;
    }

    @NotApi
    interface Streaming extends SingleCallDecoder {
        void observe(
                Optional<Consumer<String>> text,
                Runnable stopPreview,
                Optional<ObjIntConsumer<SearchObservation>> search);

        @NotApi
        OriginalObservations.Partial partial();
    }

    record FinishInput(
            TransportSubmission.OriginalAttempt original,
            TransportExchange.Received received,
            SingleCallProjection.Encoding.Encoded encoding,
            Predicate<ReportedUrl.Value> citationDestination,
            OriginalObservations observations) {}

    default Decoded finish(FinishInput input) {
        return finish(
                input.original(),
                input.received(),
                input.encoding(),
                input.citationDestination(),
                input.observations());
    }

    Decoded finish(
            TransportSubmission.OriginalAttempt original,
            TransportExchange.Received received,
            SingleCallProjection.Encoding.Encoded encoding,
            Predicate<ReportedUrl.Value> citationDestination,
            OriginalObservations observations);

    @NotApi
    enum End {
        DONE,
        TOOL_CALLS,
        LENGTH,
        FILTERED,
        REFUSED,
        PAUSED,
        TOO_LONG,
        FAILED
    }

    /** An ordered provider call. Only an accepted item identifies an executable tool. */
    @NotApi
    sealed interface Invocation {
        ProviderCallId call();

        default boolean matches(ToolResult result) {
            return call().equals(result.call())
                    && (this instanceof Accepted || result instanceof ToolResult.ClosedError);
        }

        record Accepted(ToolChoice choice) implements Invocation {
            public Accepted {
                Objects.requireNonNull(choice);
            }

            @Override
            public ProviderCallId call() {
                return choice.call();
            }
        }

        enum Problem {
            UNDECLARED,
            INVALID_ARGUMENTS
        }

        record Rejected(ProviderCallId call, String wireName, JsonValue arguments, Problem problem)
                implements Invocation {
            public Rejected {
                Objects.requireNonNull(call);
                Objects.requireNonNull(wireName);
                Objects.requireNonNull(arguments);
                Objects.requireNonNull(problem);
            }

            @Override
            public String toString() {
                return "Rejected[" + problem + "]";
            }
        }
    }

    record Reply(End end, List<JsonValue> parts, List<Invocation> invocations) {
        public Reply {
            parts = List.copyOf(parts);
            invocations = List.copyOf(invocations);
        }

        @Override
        public String toString() {
            return "Reply[" + end + "]";
        }
    }

    record Decoded(
            ExchangeId exchange, CallOutcome outcome, Optional<VerifiedTurn> continuation, Optional<Reply> reply) {
        public Decoded(ExchangeId exchange, CallOutcome outcome, Optional<VerifiedTurn> continuation) {
            this(exchange, outcome, continuation, Optional.empty());
        }

        public Decoded withReply(Reply reply) {
            return new Decoded(exchange, outcome, continuation, Optional.of(reply));
        }
    }

    @NotApi
    @FunctionalInterface
    interface VerifiedTurn {
        default int leadingBytes() {
            return 0;
        }

        /** Returns the verified protocol sequence only after validating the complete ordered result group. */
        Optional<Bytes> sequence(List<ToolResult> orderedResults);
    }
}
