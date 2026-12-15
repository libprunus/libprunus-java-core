package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.text.Utf8;

@NotApi
public final class ReceivedHeaders {

    private static final int FIELD_FRAMING_BYTES = 4;
    private final List<ReceivedHeader> fields;
    private final int headerBytes;
    private final int representationBytes;

    private ReceivedHeaders(Builder builder) {
        fields = List.copyOf(builder.fields);
        headerBytes = builder.limits.headerBytes();
        representationBytes = headerBytes - builder.remaining;
    }

    public static Builder builder(ReceptionLimits limits) {
        return new Builder(require(limits, "reception limits", OUTCOME));
    }

    public static boolean admitsCount(ReceptionLimits limits, int count) {
        return count <= require(limits, "reception limits", OUTCOME).headerCount();
    }

    public List<ReceivedHeader> fields() {
        return fields;
    }

    int representationBytes() {
        return representationBytes;
    }

    public RetryAfter inspectRetryAfter(Instant observedAt) {
        require(observedAt, "response observation time", OUTCOME);
        List<String> values = new ArrayList<>();
        for (ReceivedHeader field : fields) {
            if ("Retry-After".equalsIgnoreCase(field.name())) {
                values.add(field.value());
            }
        }
        return RetryAfterParser.parse(values, headerBytes, observedAt);
    }

    @NotApi
    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private final List<ReceivedHeader> fields = new ArrayList<>();
        private final ReceptionLimits limits;
        private int remaining;

        private Builder(ReceptionLimits limits) {
            this.limits = limits;
            remaining = limits.headerBytes();
        }

        public Builder accept(String name, String value) {
            if (!admitsCount(limits, fields.size() + 1)) {
                throw OUTCOME.invalid(RefusalRule.LIMIT_EXCEEDED, "header count", "Header count exceeds the limit");
            }
            require(name, "received header name", OUTCOME);
            require(value, "received header value", OUTCOME);
            int available = remaining - FIELD_FRAMING_BYTES;
            Utf8.Measured measurement = new Utf8.Measured();
            int used = measure(name, available, measurement);
            int total = used + measure(value, available - used, measurement) + FIELD_FRAMING_BYTES;
            remaining -= total;
            fields.add(ReceivedHeader.parsed(name, value));
            return this;
        }

        private static int measure(String text, int budget, Utf8.Measured measurement) {
            if (text.length() > budget) {
                throw OUTCOME.invalid(RefusalRule.LIMIT_EXCEEDED, "header bytes", "Header bytes exceed the limit");
            }
            return switch (Utf8.measureWithin(text, budget, measurement)) {
                case Utf8.Measured measured -> measured.bytes();
                case Utf8.Refused refused ->
                    throw OUTCOME.invalid(
                            RefusalRule.fromUtf8(refused), "header bytes", "Invalid received header representation");
            };
        }

        public ReceivedHeaders build() {
            lifecycle.consume(OUTCOME, "received headers");
            return new ReceivedHeaders(this);
        }
    }
}
