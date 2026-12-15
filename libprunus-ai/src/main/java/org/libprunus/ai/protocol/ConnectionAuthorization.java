package org.libprunus.ai.protocol;

import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;

@NotApi
@FunctionalInterface
public interface ConnectionAuthorization {

    Decision decide(ConnectionObservation observation);

    @NotApi
    enum Refusal {
        DENIED(RefusalRule.AUTHORITY_FAILURE),
        UNAVAILABLE(RefusalRule.MISSING_AUTHORITY_RESULT),
        CONNECTION_CHANGED(RefusalRule.BINDING);

        private final RefusalRule rule;

        Refusal(RefusalRule rule) {
            this.rule = rule;
        }

        public void record() {
            RuleRefusal.record(rule, "connection authorization");
        }
    }

    @NotApi
    enum Decision {
        ALLOW,
        DENY,
        UNAVAILABLE
    }
}
