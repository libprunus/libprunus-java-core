package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

public final class TransportEvidence {

    private final Optional<Integer> status;
    private final Optional<String> providerCode;
    private final Set<ObservationProblem> problems;
    private final Optional<RetryAfterKind> retryAfter;

    private TransportEvidence(Builder builder) {
        status = builder.status;
        providerCode = builder.providerCode;
        problems = builder.problems;
        retryAfter = builder.retryAfter;
    }

    @NotApi
    public static Builder builder() {
        return new Builder();
    }

    @NotApi
    public static boolean isValidStatus(int status) {
        return status >= 100 && status <= 599;
    }

    TransportEvidence withProviderCode(String code) {
        var builder = new Builder();
        status.ifPresent(builder::status);
        builder.providerCode(code).problems(problems);
        retryAfter.ifPresent(kind -> builder.retryAfter = Optional.of(kind));
        return builder.build();
    }

    /** Adds the provider code an adapter verified and the problems it found to the facts the transport recorded. */
    @NotApi
    public TransportEvidence with(Optional<String> verifiedCode, Set<ObservationProblem> foundProblems) {
        BuilderLifecycle.require(verifiedCode, "provider code", OUTCOME);
        BuilderLifecycle.require(foundProblems, "observation problems", OUTCOME, PLURAL);
        var builder = new Builder();
        status.ifPresent(builder::status);
        verifiedCode.or(() -> providerCode).ifPresent(builder::providerCode);
        var merged = EnumSet.noneOf(ObservationProblem.class);
        merged.addAll(problems);
        merged.addAll(foundProblems);
        builder.problems(merged);
        retryAfter.ifPresent(kind -> builder.retryAfter = Optional.of(kind));
        return builder.build();
    }

    public Optional<Integer> status() {
        return status;
    }

    public Optional<String> providerCode() {
        return providerCode;
    }

    public Set<ObservationProblem> problems() {
        return problems;
    }

    /** Empty when the Retry-After field was unchecked. */
    public Optional<RetryAfterKind> retryAfter() {
        return retryAfter;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof TransportEvidence value
                && status.equals(value.status)
                && providerCode.equals(value.providerCode)
                && problems.equals(value.problems)
                && retryAfter.equals(value.retryAfter);
    }

    @Override
    public int hashCode() {
        int hash = status.hashCode();
        hash = 31 * hash + providerCode.hashCode();
        hash = 31 * hash + problems.hashCode();
        return 31 * hash + retryAfter.hashCode();
    }

    @NotApi
    public static final class Builder {

        private Optional<Integer> status = Optional.empty();
        private Optional<String> providerCode = Optional.empty();
        private Set<ObservationProblem> problems = Set.of();
        private Optional<RetryAfterKind> retryAfter = Optional.empty();
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        public Builder status(Integer value) {
            BuilderLifecycle.require(value, "http response status", OUTCOME);
            if (!isValidStatus(value)) {
                throw OUTCOME.invalid(RefusalRule.RANGE, "http response status", "Invalid HTTP response status");
            }
            status = Optional.of(value);
            return this;
        }

        public Builder providerCode(String value) {
            ReportedText.require(value, "provider code");
            providerCode = Optional.of(value);
            return this;
        }

        public Builder problems(Set<ObservationProblem> value) {
            BuilderLifecycle.require(value, "observation problems", OUTCOME, PLURAL);
            problems = OUTCOME.copyOf(value, "observation problems");
            return this;
        }

        public Builder retryAfter(RetryAfter value) {
            BuilderLifecycle.require(value, "retry-after result", OUTCOME);
            retryAfter = Optional.of(RetryAfterKind.from(value));
            return this;
        }

        public TransportEvidence build() {
            lifecycle.consume(OUTCOME, "transport evidence");
            return new TransportEvidence(this);
        }
    }
}
