package org.libprunus.ai.client;

import java.util.Optional;
import java.util.OptionalLong;
import org.libprunus.ai.outcome.ObservationProblem;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.wire.ReceiveBoundary;

/** Diagnostics of one original exchange. Only handoff evidence proves transmission. */
public record ExchangeTrace(
        Stage stage,
        End end,
        Optional<ReceiveBoundary.Limit> limit,
        OptionalLong wireBytes,
        OptionalLong decodedBytes,
        OptionalLong admittedRecords,
        CallResult.Measurement precision) {
    public enum Stage {
        LOCAL_OPENING,
        CAPACITY,
        SUBMISSION,
        PRE_EXECUTE,
        EXECUTION,
        RECEPTION,
        DECODE,
        COMPLETION,
        CLEANUP
    }

    public enum End {
        PROVED_STOP,
        EOF,
        LIMIT,
        IDLE,
        DEADLINE,
        CANCELLATION,
        MISMATCHED_RESULT,
        TRANSPORT_FAILURE,
        DECODER_FAILURE,
        UNKNOWN
    }

    public static ExchangeTrace withoutLedger(Stage stage, End end) {
        return new ExchangeTrace(
                stage,
                end,
                Optional.empty(),
                OptionalLong.empty(),
                OptionalLong.empty(),
                OptionalLong.empty(),
                CallResult.Measurement.UNKNOWN);
    }

    static ExchangeTrace observed(TransportExchange.Result result) {
        var stop = result.receiveStop();
        boolean eof = stop.orElse(null) == TransportExchange.ReceiveStop.VERIFIED_EOF;
        var problems = result.evidence().problems();
        Stage stage;
        End end;
        if (result instanceof TransportExchange.NotStarted
                || result instanceof TransportExchange.StoppedBeforeHandoff) {
            stage = result.executeEntered() ? Stage.EXECUTION : Stage.PRE_EXECUTE;
            end = End.PROVED_STOP;
        } else if (result.limit().isPresent()
                || problems.contains(ObservationProblem.RECEIVE_LIMIT)
                || stop.orElse(null) == TransportExchange.ReceiveStop.BUDGET_STOP) {
            stage = Stage.RECEPTION;
            end = End.LIMIT;
        } else if (problems.contains(ObservationProblem.BODY_IDLE)) {
            stage = Stage.RECEPTION;
            end = End.IDLE;
        } else if (result.interruption().isPresent()) {
            stage = result.hasLedger() ? Stage.RECEPTION : Stage.EXECUTION;
            end = switch (result.interruption().orElseThrow()) {
                case DEADLINE -> End.DEADLINE;
                case CANCELLED -> End.CANCELLATION;
            };
        } else if (eof) {
            stage = Stage.RECEPTION;
            end = End.EOF;
        } else {
            stage = result.hasLedger() ? Stage.RECEPTION : Stage.EXECUTION;
            if (problems.contains(ObservationProblem.RESPONSE_INVALID)) {
                end = End.DECODER_FAILURE;
            } else {
                end = problems.contains(ObservationProblem.TRANSPORT_UNKNOWN) ? End.TRANSPORT_FAILURE : End.UNKNOWN;
            }
        }
        return new ExchangeTrace(
                stage,
                end,
                result.limit(),
                result.hasLedger() ? OptionalLong.of(result.wireBytesAdmitted()) : OptionalLong.empty(),
                result.hasLedger() ? OptionalLong.of(result.decodedBytesAdmitted()) : OptionalLong.empty(),
                result.hasLedger() ? OptionalLong.of(result.recordsAdmitted()) : OptionalLong.empty(),
                !result.hasLedger()
                        ? CallResult.Measurement.UNKNOWN
                        : eof ? CallResult.Measurement.EXACT : CallResult.Measurement.LOWER_BOUND);
    }

    ExchangeTrace decoding(End reason) {
        return new ExchangeTrace(Stage.DECODE, reason, limit, wireBytes, decodedBytes, admittedRecords, precision);
    }
}
