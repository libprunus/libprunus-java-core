package org.libprunus.ai.usage;

import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.Validation.USAGE;

import java.math.BigInteger;
import org.libprunus.ai.construction.BuilderLifecycle;

/** The original observations without a reported quantity. */
public final class MissingQuantities {

    private final BigInteger unreported;
    private final BigInteger notApplicable;

    private MissingQuantities(Builder builder) {
        unreported = builder.unreported;
        notApplicable = builder.notApplicable;
    }

    public static Builder builder() {
        return new Builder();
    }

    public BigInteger unreported() {
        return unreported;
    }

    public BigInteger notApplicable() {
        return notApplicable;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof MissingQuantities missing
                && unreported.equals(missing.unreported)
                && notApplicable.equals(missing.notApplicable);
    }

    @Override
    public int hashCode() {
        return 31 * unreported.hashCode() + notApplicable.hashCode();
    }

    public static final class Builder {

        private BigInteger unreported = BigInteger.ZERO;
        private BigInteger notApplicable = BigInteger.ZERO;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        public Builder unreported(BigInteger value) {
            unreported = USAGE.requireNonnegative(value, "unreported coverage", BigInteger.ZERO);
            return this;
        }

        public Builder notApplicable(BigInteger value) {
            notApplicable = USAGE.requireNonnegative(value, "not applicable coverage", BigInteger.ZERO);
            return this;
        }

        public MissingQuantities build() {
            lifecycle.consume(DEFAULT, "missing quantities");
            return new MissingQuantities(this);
        }
    }
}
