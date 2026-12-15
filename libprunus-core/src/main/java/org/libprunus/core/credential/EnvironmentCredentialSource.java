package org.libprunus.core.credential;

import java.util.Map;

public final class EnvironmentCredentialSource implements CredentialSource, AutoCloseable {
    private final Purpose purpose;
    private final Map<Binding, String> variables;
    private boolean closed;

    public EnvironmentCredentialSource(Purpose purpose, Map<Binding, String> variables) {
        this.purpose = purpose;
        this.variables = Map.copyOf(variables);
    }

    @Override
    public synchronized CredentialUseResult useOnce(CredentialUseRequest request, CredentialConsumer consumer) {
        if (request.purpose() != purpose) {
            return CredentialUseResult.UNAVAILABLE;
        }
        String name = variables.get(request.binding());
        if (closed || name == null) {
            return CredentialUseResult.UNAVAILABLE;
        }
        String value = System.getenv(name);
        return value == null ? CredentialUseResult.UNAVAILABLE : CredentialSource.lend(value.toCharArray(), consumer);
    }

    @Override
    public synchronized void close() {
        closed = true;
    }
}
