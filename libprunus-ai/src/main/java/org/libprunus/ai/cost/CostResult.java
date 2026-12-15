package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.COST;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.decimal.DecimalValue;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.usage.Dimension;

public final class CostResult {

    public record Component(
            Dimension dimension, Optional<BigInteger> quantity, Optional<BigDecimal> amount, Set<CostIssue> issues) {
        public Component {
            issues = Set.copyOf(issues);
        }
    }

    private final List<Component> components;
    private final Optional<Currency> currency;
    private final Optional<BigDecimal> subtotal;
    private final Set<CostIssue> issues;

    private CostResult(Builder builder) {
        components = builder.components;
        currency = builder.currency;
        subtotal = builder.subtotal == null ? Optional.empty() : Optional.of(DecimalValue.canonical(builder.subtotal));
        issues = builder.issues;
        if (subtotal.isPresent() && currency.isEmpty()) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "subtotal currency",
                    new IllegalStateException("A subtotal requires a currency"));
        }
    }

    static Builder builder() {
        return new Builder();
    }

    public List<Component> components() {
        return components;
    }

    public Optional<Currency> currency() {
        return currency;
    }

    public Optional<BigDecimal> subtotal() {
        return subtotal;
    }

    public Set<CostIssue> issues() {
        return issues;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CostResult result
                && currency.equals(result.currency)
                && subtotal.equals(result.subtotal)
                && issues.equals(result.issues);
    }

    @Override
    public int hashCode() {
        return Objects.hash(currency, subtotal, issues);
    }

    static final class Builder {

        private List<Component> components = List.of();
        private Optional<Currency> currency = Optional.empty();
        private @Nullable BigDecimal subtotal;
        private Set<CostIssue> issues = Set.of();
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        Builder components(List<Component> values) {
            components = List.copyOf(values);
            return this;
        }

        Builder currency(Currency value) {
            currency = Optional.of(BuilderLifecycle.require(value, "currency", COST));
            return this;
        }

        Builder subtotal(BigDecimal value) {
            subtotal = COST.requireNonnegative(value, "subtotal", BigDecimal.ZERO);
            return this;
        }

        Builder issues(Set<CostIssue> value) {
            issues = Set.copyOf(BuilderLifecycle.require(value, "issues", COST, PLURAL));
            return this;
        }

        CostResult build() {
            lifecycle.consume(DEFAULT, "cost result");
            return new CostResult(this);
        }
    }
}
