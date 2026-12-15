package org.libprunus.ai.protocol;

import java.util.List;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.core.annotation.NotApi;

public interface ProtocolProvider {

    final class ConfigurationRefusal extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            PROTOCOL,
            RESPONSE_LIMITS,
            CONFLICTING_POOL,
            ENDPOINT,
            CREDENTIAL_SOURCE,
            DUPLICATE_MODEL,
            DUPLICATE_REVISION
        }

        private final Reason reason;

        public ConfigurationRefusal(Reason reason) {
            super(
                    switch (reason) {
                        case PROTOCOL -> "Protocol compilation failed";
                        case RESPONSE_LIMITS -> "Invalid response capacity";
                        case CONFLICTING_POOL -> "Conflicting response pools";
                        case ENDPOINT -> "Model endpoint is required";
                        case CREDENTIAL_SOURCE -> "Registered credential source is required";
                        case DUPLICATE_MODEL -> "Current model must be unique";
                        case DUPLICATE_REVISION -> "Registration must be unique";
                    });
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    List<ProtocolId> protocols();

    @NotApi
    ProtocolPlan compile(ProtocolRegistration registration);
}
