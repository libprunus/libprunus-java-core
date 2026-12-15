package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.RefusalReason;
import org.libprunus.ai.outcome.RetryAfter;
import org.libprunus.json.JsonObject;

/** Reads an error envelope of the create operation; anything it does not prove stays uncertain. */
final class ResponsesRejection {
    private static final int RATE_LIMITED = 429;
    private static final Set<String> EXHAUSTED = Set.of(
            "credit_balance_exhausted",
            "organization_spend_limit_exceeded",
            "project_spend_limit_exceeded",
            "organization_usage_limit_exceeded",
            "insufficient_quota");

    private ResponsesRejection() {}

    static Optional<CallOutcome> read(
            int status,
            @Nullable JsonObject body,
            Optional<RetryAfter> delay,
            ExchangeId exchange,
            OriginalObservations observations) {
        if (!(member(body, "error") instanceof JsonObject error)) {
            return Optional.empty();
        }
        var code = Optional.ofNullable(string(error, "code"));
        if (status == RATE_LIMITED
                && (code.filter(EXHAUSTED::contains).isPresent()
                        || "insufficient_quota".equals(string(error, "type")))) {
            return Optional.of(observations.refused(exchange, RefusalReason.SPEND_LIMIT, code));
        }
        if (status == RATE_LIMITED || status == 503) {
            return Optional.of(observations.turnedAway(exchange, delay.orElseGet(RetryAfter.Missing::new), code));
        }
        var reason = reason(status);
        return reason == null ? Optional.empty() : Optional.of(observations.refused(exchange, reason, code));
    }

    private static @Nullable RefusalReason reason(int status) {
        return switch (status) {
            case 400 -> RefusalReason.INVALID_REQUEST;
            case 401 -> RefusalReason.AUTHENTICATION;
            case 403 -> RefusalReason.PERMISSION;
            case 404 -> RefusalReason.MODEL_OR_RESOURCE_UNAVAILABLE;
            case 413 -> RefusalReason.TOO_LARGE;
            default -> null;
        };
    }
}
