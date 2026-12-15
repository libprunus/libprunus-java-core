package org.libprunus.ai.routing;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;

public sealed interface EndpointAuthentication {
    static EndpointAuthentication bearer() {
        return Standard.BEARER;
    }

    static EndpointAuthentication rawHeader(String name) {
        return new RawHeader(name);
    }

    static EndpointAuthentication none() {
        return Standard.NONE;
    }

    default boolean requiresCredential() {
        return this != Standard.NONE;
    }

    enum Standard implements EndpointAuthentication {
        BEARER,
        NONE
    }

    record RawHeader(String name) implements EndpointAuthentication {
        public RawHeader {
            BuilderLifecycle.require(name, "credential header name", DEFAULT);
        }

        @Override
        public String toString() {
            return "RawHeader";
        }
    }
}
