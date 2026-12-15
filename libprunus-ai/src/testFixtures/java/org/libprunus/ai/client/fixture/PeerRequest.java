package org.libprunus.ai.client.fixture;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.bytes.Bytes;

/**
 * A request as the peer received it. {@code connection} is the 1-based number of the accepted connection that
 * carried it; requests on one persistent connection share it. {@code method} is wire input and is not refused
 * when unknown. Built only through {@link #builder()}.
 */
public final class PeerRequest {
    private final int connection;
    private final String method;
    private final String target;
    private final Map<String, List<String>> headers;
    private final Bytes body;

    private PeerRequest(Builder builder, String method, String target) {
        this.connection = builder.connection;
        this.method = method;
        this.target = target;
        var sorted = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        builder.headers.forEach((name, values) -> sorted.put(name, List.copyOf(values)));
        this.headers = Collections.unmodifiableMap(sorted);
        this.body = builder.body;
    }

    public static Builder builder() {
        return new Builder();
    }

    public int connection() {
        return connection;
    }

    public String method() {
        return method;
    }

    /** The request target as sent, query included. */
    public String target() {
        return target;
    }

    public Map<String, List<String>> headers() {
        return headers;
    }

    public Bytes body() {
        return body;
    }

    /** The target without its query. */
    public String path() {
        int query = target.indexOf('?');
        return query < 0 ? target : target.substring(0, query);
    }

    public String bodyText() {
        return new String(body.toArray(), UTF_8);
    }

    /** Header values by case-insensitive name; empty when absent. */
    public List<String> values(String name) {
        return headers.getOrDefault(name, List.of());
    }

    @Override
    public String toString() {
        return "PeerRequest[connection=" + connection + ", " + method + " " + target + "]";
    }

    public static final class Builder {
        private int connection;
        private @Nullable String method;
        private @Nullable String target;
        private Map<String, List<String>> headers = Map.of();
        private Bytes body = Bytes.copyOf(new byte[0]);

        private Builder() {}

        public Builder connection(int connection) {
            this.connection = connection;
            return this;
        }

        public Builder method(String method) {
            this.method = method;
            return this;
        }

        public Builder target(String target) {
            this.target = target;
            return this;
        }

        public Builder headers(Map<String, List<String>> headers) {
            this.headers = headers;
            return this;
        }

        public Builder body(Bytes body) {
            this.body = body;
            return this;
        }

        public PeerRequest build() {
            String builtMethod = method;
            String builtTarget = target;
            if (builtMethod == null || builtTarget == null) {
                throw new IllegalStateException("A peer request needs a method and a target");
            }
            return new PeerRequest(this, builtMethod, builtTarget);
        }
    }
}
