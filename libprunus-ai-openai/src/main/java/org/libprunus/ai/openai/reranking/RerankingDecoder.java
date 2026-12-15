package org.libprunus.ai.openai.reranking;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.ReceivedHeader;
import org.libprunus.ai.outcome.ReportedUrl;
import org.libprunus.ai.protocol.DecodingExchange;
import org.libprunus.ai.protocol.SingleCallDecoder;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.ai.wire.ReceiveBoundary.ReceivedRecord;
import org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition;
import org.libprunus.core.bytes.Bytes;

final class RerankingDecoder implements SingleCallDecoder {

    private enum Stage {
        HEAD,
        BODY,
        RECEIVED,
        CLOSED
    }

    private final DecodingExchange exchange;
    private final RerankingRequest projection;
    private Stage stage = Stage.HEAD;
    private @Nullable Bytes body;

    RerankingDecoder(DecodingExchange exchange, RerankingRequest projection) {
        this.exchange = exchange;
        this.projection = projection;
    }

    @Override
    public RecordDisposition head(TransportExchange.ResponseHead head) {
        if (stage != Stage.HEAD || head.status() != 200 || !hasJsonContentType(head.headers())) {
            return stop(RefusalRule.FORMAT, "reranking response head");
        }
        stage = Stage.BODY;
        return RecordDisposition.ACCEPT;
    }

    private static boolean hasJsonContentType(List<ReceivedHeader> headers) {
        boolean found = false;
        for (var header : headers) {
            if ("content-type".equalsIgnoreCase(header.name())) {
                String value = header.value();
                int parameter = value.indexOf(';');
                String media = parameter < 0 ? value : value.substring(0, parameter);
                if (found || !"application/json".equalsIgnoreCase(media.strip())) {
                    return false;
                }
                if (parameter >= 0
                        && !"charset=utf-8"
                                .equalsIgnoreCase(value.substring(parameter + 1).strip())) {
                    return false;
                }
                found = true;
            }
        }
        return found;
    }

    @Override
    public RecordDisposition record(ReceivedRecord record) {
        if (record.eventName().isPresent()) {
            return stop(RefusalRule.FORMAT, "reranking record framing");
        }
        return receive(record.data());
    }

    /** Refused: a record without the receive boundary's admission and event name is never decoded. */
    @Override
    public void acceptRecord(Bytes record) {
        stop(RefusalRule.FORMAT, "reranking record admission");
    }

    private RecordDisposition receive(Bytes record) {
        if (stage != Stage.BODY) {
            return stop(RefusalRule.INVALID_SEQUENCE, "reranking record");
        }
        if (record.size() > exchange.reception().recordBytes()
                || record.size() > exchange.reception().decodedBytes()) {
            return stop(RefusalRule.LIMIT_EXCEEDED, "reranking record");
        }
        body = record;
        stage = Stage.RECEIVED;
        return RecordDisposition.ACCEPT;
    }

    private RecordDisposition stop(RefusalRule rule, String subject) {
        if (stage != Stage.CLOSED) {
            RuleRefusal.record(rule, subject);
        }
        body = null;
        stage = Stage.CLOSED;
        return RecordDisposition.STOP;
    }

    @Override
    public Decoded finish(
            OriginalAttempt original,
            TransportExchange.Received received,
            SingleCallProjection.Encoding.Encoded encoding,
            Predicate<ReportedUrl.Value> citationDestination,
            OriginalObservations observations) {
        var record = body;
        if (stage != Stage.RECEIVED
                || record == null
                || !(encoding instanceof RerankingRequest.Prepared prepared)
                || prepared.projection() != projection
                || prepared.request() != original.request()
                || !exchange.exchange().equals(original.exchange())
                || !exchange.destination().equals(original.destination())
                || !exchange.route().equals(original.route())
                || !received.belongsTo(original)
                || !complete(received)) {
            stop(RefusalRule.BINDING, "reranking completion");
            return decoded(observations.uncertain());
        }
        var processing = projection.processing(original);
        if (processing.isEmpty()) {
            stop(RefusalRule.BINDING, "reranking model");
            return decoded(observations.uncertain());
        }
        body = null;
        stage = Stage.CLOSED;
        var result = JsonRecordReader.open(exchange.reception())
                .read(record, cursor -> RerankingResponse.read(cursor, prepared, record.size()));
        if (result instanceof JsonRecordReader.Result.Accepted<RerankingResponse> accepted) {
            var response = accepted.value();
            return decoded(observations.answered(
                    original.exchange(), response.answer(), processing.orElseThrow(), response.usage()));
        }
        return decoded(observations.uncertain());
    }

    private boolean complete(TransportExchange.Received received) {
        return exchange.exchange().equals(received.exchange())
                && received.executeEntered()
                && received.handoff() instanceof HandoffEvidence.Proven proof
                && exchange.exchange().equals(proof.exchange())
                && received.evidence().status().orElse(0) == 200
                && received.evidence().problems().isEmpty()
                && received.receiveStop().orElse(null) == TransportExchange.ReceiveStop.VERIFIED_EOF;
    }

    private Decoded decoded(CallOutcome outcome) {
        return new Decoded(exchange.exchange(), outcome, Optional.empty());
    }
}
