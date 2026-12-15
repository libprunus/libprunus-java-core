package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;

public final class RetentionPolicy {

    private final Map<RetentionMechanism, RetentionBounds> mechanisms;

    private RetentionPolicy(Builder builder) {
        mechanisms = DEFAULT.copyOf(require(builder.mechanisms, "mechanisms", DEFAULT, PLURAL), "mechanisms");
    }

    public static Builder builder() {
        return new Builder();
    }

    public Map<RetentionMechanism, RetentionBounds> mechanisms() {
        return mechanisms;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof RetentionPolicy value && mechanisms.equals(value.mechanisms);
    }

    @Override
    public int hashCode() {
        return mechanisms.hashCode();
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable Map<RetentionMechanism, RetentionBounds> mechanisms;

        private Builder() {}

        public Builder mechanisms(Map<RetentionMechanism, RetentionBounds> value) {
            mechanisms = require(value, "mechanisms", DEFAULT, PLURAL);
            return this;
        }

        public RetentionPolicy build() {
            lifecycle.consume(DEFAULT, "retention policy");
            return new RetentionPolicy(this);
        }
    }
}
