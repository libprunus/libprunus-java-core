package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

public final class RedirectResponse {

    private static final BoundRefusal HEADER_COUNT =
            BoundRefusal.withMessage(OUTCOME, RefusalRule.LIMIT_EXCEEDED, "Redirect header count exceeds the limit");
    private static final BoundRefusal HEADER_BYTES =
            BoundRefusal.withMessage(OUTCOME, RefusalRule.LIMIT_EXCEEDED, "Redirect headers exceed the byte limit");
    private static final BoundRefusal BODY_BYTES =
            BoundRefusal.withMessage(OUTCOME, RefusalRule.LIMIT_EXCEEDED, "Redirect body exceeds the byte limit");

    private final ExchangeId exchange;
    private final int status;
    private final List<ReceivedHeader> headers;
    private final Bytes body;
    private final TransportEvidence evidence;

    @NotApi
    public RedirectResponse(
            ExchangeId exchange,
            int status,
            ReceivedHeaders headers,
            Bytes body,
            TransportEvidence evidence,
            ReceptionLimits reception) {
        this.exchange = require(exchange, "redirect exchange", OUTCOME, "Redirect exchange is required");
        if (status < 300 || status >= 400) {
            throw OUTCOME.invalid(RefusalRule.RANGE, "redirect status", "Redirect status must be in the 3xx range");
        }
        this.status = status;
        this.headers = require(headers, "redirect headers", OUTCOME, "Redirect headers are required")
                .fields();
        this.body = require(body, "redirect body", OUTCOME, "Redirect body is required");
        this.evidence = require(evidence, "redirect evidence", OUTCOME, "Redirect evidence is required");
        require(reception, "reception limits", OUTCOME);
        if (evidence.status().isPresent() && evidence.status().get() != status) {
            throw OUTCOME.invalid(
                    RefusalRule.CONSISTENCY, "redirect status", "Redirect status differs from transport evidence");
        }
        requireLength(this.headers.size(), "redirect header count", reception.headerCount(), HEADER_COUNT);
        requireLength(headers.representationBytes(), "redirect header bytes", reception.headerBytes(), HEADER_BYTES);
        int maximumBodyBytes =
                (int) Math.min(reception.recordBytes(), Math.min(reception.wireBytes(), reception.decodedBytes()));
        requireLength(body.size(), "redirect body", maximumBodyBytes, BODY_BYTES);
    }

    @NotApi
    public ExchangeId exchange() {
        return exchange;
    }

    public int status() {
        return status;
    }

    public List<ReceivedHeader> headers() {
        return headers;
    }

    public Bytes body() {
        return body;
    }

    public TransportEvidence evidence() {
        return evidence;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof RedirectResponse value
                && exchange.equals(value.exchange)
                && status == value.status
                && headers.equals(value.headers)
                && body.equals(value.body)
                && evidence.equals(value.evidence);
    }

    @Override
    public int hashCode() {
        int hash = 31 * exchange.hashCode() + status;
        hash = 31 * hash + headers.hashCode();
        hash = 31 * hash + body.hashCode();
        return 31 * hash + evidence.hashCode();
    }
}
