package org.libprunus.ai.protocol;

import java.time.Instant;
import java.util.Optional;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.TransportExchange.ReceiveStop;
import org.libprunus.ai.protocol.TransportExchange.ResultBuilder;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.core.annotation.NotApi;

abstract class TransportResultFacts {

    private final ExchangeId exchange;
    private final Optional<Instant> notAfter;
    private final HandoffEvidence handoff;
    private final TransportEvidence evidence;
    private final boolean executeEntered;
    private final long wireBytes;
    private final long decodedBytes;
    private final int records;
    private final Optional<ReceiveStop> receiveStop;
    private final Optional<ReceiveBoundary.Limit> limit;
    private final boolean hasLedger;
    private final Optional<TransportExchange.Interruption> interruption;

    @NotApi
    public final Optional<ReceiveBoundary.Limit> limit() {
        return limit;
    }

    @NotApi
    public final boolean hasLedger() {
        return hasLedger;
    }

    @NotApi
    public final Optional<TransportExchange.Interruption> interruption() {
        return interruption;
    }

    TransportResultFacts(ResultBuilder builder) {
        limit = builder.limit;
        hasLedger = builder.hasLedger;
        interruption = builder.interruption;
        exchange = builder.exchange;
        notAfter = builder.notAfter;
        handoff = builder.handoff;
        evidence = builder.evidence;
        executeEntered = builder.executeEntered;
        wireBytes = builder.wireBytes;
        decodedBytes = builder.decodedBytes;
        records = builder.records;
        receiveStop = Optional.ofNullable(builder.receiveStop);
    }

    @NotApi
    public final ExchangeId exchange() {
        return exchange;
    }

    @NotApi
    public final Optional<Instant> notAfter() {
        return notAfter;
    }

    @NotApi
    public final HandoffEvidence handoff() {
        return handoff;
    }

    @NotApi
    public final TransportEvidence evidence() {
        return evidence;
    }

    @NotApi
    public final boolean executeEntered() {
        return executeEntered;
    }

    @NotApi
    public final long wireBytesAdmitted() {
        return wireBytes;
    }

    @NotApi
    public final long decodedBytesAdmitted() {
        return decodedBytes;
    }

    @NotApi
    public final int recordsAdmitted() {
        return records;
    }

    @NotApi
    public final Optional<ReceiveStop> receiveStop() {
        return receiveStop;
    }
}
