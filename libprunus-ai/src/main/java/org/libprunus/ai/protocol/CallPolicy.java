package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.Validation.WIRE;

import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;
import org.libprunus.ai.wire.Header;
import org.libprunus.core.annotation.NotApi;

public abstract class CallPolicy<C, F extends Enum<F> & CallPolicy.Field> {

    public enum Presence {
        REQUIRED,
        OPTIONAL
    }

    public interface Field {
        String headerName();

        Presence presence();
    }

    public abstract static class Sink<F extends Enum<?>> {
        private String @Nullable [] headerNames;
        private int headerFieldBytes;
        private long put;

        @NotApi
        protected Sink() {}

        public final void put(F field, @Nullable String value) {
            if (value == null) {
                return;
            }
            Header.requireValue(value, headerFieldBytes);
            int ordinal = field.ordinal();
            put |= 1L << ordinal;
            add(Objects.requireNonNull(headerNames)[ordinal], value);
        }

        @NotApi
        protected abstract void add(String name, String checkedValue);
    }

    @NotApi
    public record Offered<C>(CallPolicy<C, ?> policy, C values) {
        private void writeTo(Sink<?> sink) {
            policy.writeOffered(values, sink);
        }
    }

    private final F[] fields;
    private final String[] headerNames;
    private final Header[] fixedHeaders;
    private final int headerFieldBytes;
    private final long requiredMask;

    protected CallPolicy(Class<F> fieldType, ConstructionBounds bounds, Header... fixedHeaders) {
        fields = fieldType.getEnumConstants();
        if (fields.length > Long.SIZE) {
            throw DEFAULT.invalid(
                    RefusalRule.LIMIT_EXCEEDED, "call policy fields", "Call policy exceeds " + Long.SIZE + " fields");
        }
        headerFieldBytes = bounds.headerFieldBytes();
        headerNames = new String[fields.length];
        long required = 0;
        for (F field : fields) {
            String name = field.headerName();
            requirePolicyName(name);
            int ordinal = field.ordinal();
            headerNames[ordinal] = name;
            if (field.presence() == Presence.REQUIRED) {
                required |= 1L << ordinal;
            }
        }
        requiredMask = required;
        this.fixedHeaders = fixedHeaders.clone();
        for (Header header : this.fixedHeaders) {
            requirePolicyName(header.name());
            Header.requireValue(header.value(), headerFieldBytes);
        }
    }

    protected abstract void write(C values, Sink<F> sink);

    @NotApi
    public static void apply(@Nullable CallPolicy<?, ?> registered, Sink<?> sink, OriginalAttempt attempt) {
        var offered = attempt.offered;
        if (offered != null && offered.policy() != registered) {
            throw unregisteredPolicy();
        }
        if (registered == null) {
            return;
        }
        for (Header header : registered.fixedHeaders) {
            sink.add(header.name(), header.value());
        }
        if (offered != null) {
            offered.writeTo(sink);
        }
        if ((sink.put & registered.requiredMask) != registered.requiredMask) {
            throw DEFAULT.missing(RefusalRule.REQUIRED, "call policy value");
        }
    }

    private static IllegalArgumentException unregisteredPolicy() {
        return DEFAULT.invalid(RefusalRule.BINDING, "call policy", "Call policy is not registered");
    }

    final void requireUnclaimed(String credentialHeader) {
        for (var fixed : fixedHeaders) requireDifferent(credentialHeader, fixed.name());
        for (var declared : headerNames) requireDifferent(credentialHeader, declared);
    }

    private static void requireDifferent(String credentialHeader, String name) {
        DEFAULT.requireCondition(
                !credentialHeader.equalsIgnoreCase(name),
                "credential header",
                RefusalRule.CONSTRAINT,
                "Credential header conflicts with call policy");
    }

    private void requirePolicyName(String name) {
        Header.requireName(name, headerFieldBytes);
        if (Header.isOwnedRequestField(name)) {
            throw WIRE.invalid(RefusalRule.CONSTRAINT, "request header", "Request header is owned by transport");
        }
    }

    // The erased sink is lent only to the selected policy's write.
    @SuppressWarnings("unchecked")
    private void writeOffered(C values, Sink<?> sink) {
        sink.headerNames = headerNames;
        sink.headerFieldBytes = headerFieldBytes;
        try {
            write(values, (Sink<F>) sink);
        } catch (IllegalArgumentException refusal) {
            throw refusal;
        } catch (RuntimeException failure) {
            throw DEFAULT.invalid(RefusalRule.FAILED, "call policy", "Call policy could not write values");
        }
    }
}
