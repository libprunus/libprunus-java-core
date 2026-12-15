package org.libprunus.ai.http;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Set;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.message.BasicHttpRequest;
import org.apache.hc.core5.http.nio.AsyncEntityProducer;
import org.apache.hc.core5.http.nio.AsyncRequestProducer;
import org.apache.hc.core5.http.nio.DataStreamChannel;
import org.apache.hc.core5.http.nio.RequestChannel;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.Validation;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.CallPolicy;
import org.libprunus.ai.protocol.TransportConfiguration.TraceContext;
import org.libprunus.ai.routing.EndpointAuthentication;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.core.bytes.Bytes;

final class HttpRequestProducer extends CallPolicy.Sink<Enum<?>> implements AsyncRequestProducer {

    enum Method {
        FROZEN_REQUEST_METHOD,
        HEAD
    }

    private static final String BEARER_PREFIX = "Bearer ";

    private final String credentialName;
    private final boolean raw;
    private final boolean protocolApiKeyHeader;
    private final BasicHttpRequest request;
    private final @Nullable Entity body;
    private @Nullable Authorization authorization;

    private HttpRequestProducer(
            BasicHttpRequest request,
            @Nullable Entity body,
            FrozenRequest.Authentication authentication,
            HttpClientAssembly.BoundEndpoint endpoint) {
        var registration = endpoint.endpoint().registration();
        protocolApiKeyHeader =
                registration.usesProtocolAuthentication() && authentication == FrozenRequest.Authentication.API_KEY;
        var application = registration.authentication();
        raw = application instanceof EndpointAuthentication.RawHeader;
        credentialName = application instanceof EndpointAuthentication.RawHeader named
                ? named.name()
                : protocolApiKeyHeader ? "x-api-key" : "Authorization";
        this.request = request;
        this.body = body;
    }

    static HttpRequestProducer create(FrozenRequest frozen, HttpClientAssembly.BoundEndpoint endpoint, Method method) {
        String name =
                method == Method.HEAD ? Method.HEAD.name() : frozen.method().name();
        String target = frozen.requestTarget(endpoint.endpoint().registration().origin());
        var request = new BasicHttpRequest(name, endpoint.host(), target);
        for (var field : frozen.headers()) {
            request.addHeader(field.name(), field.value());
        }
        request.addHeader("Accept-Encoding", "identity");
        Bytes bytes = frozen.body();
        return new HttpRequestProducer(
                request, bytes.size() == 0 ? null : new Entity(bytes), frozen.authentication(), endpoint);
    }

    void trace(TraceContext trace) {
        request.addHeader("traceparent", trace.traceparent());
        trace.tracestate().ifPresent(value -> request.addHeader("tracestate", value));
    }

    void requireFreeCredentialField() {
        if (request.containsHeader(credentialName)) {
            throw Validation.WIRE.invalid(
                    RefusalRule.CONSTRAINT, "credential header", "Credential header conflicts with request field");
        }
    }

    void prepareAuthorization(char[] material) {
        for (char character : material) {
            if (character < 0x20 || character == 0x7f) {
                throw Validation.WIRE.invalid(
                        RefusalRule.INVALID_SYNTAX, "credential header", "Invalid credential header");
            }
        }
        var value = raw || protocolApiKeyHeader
                ? new String(material)
                : new StringBuilder(BEARER_PREFIX.length() + material.length)
                        .append(BEARER_PREFIX)
                        .append(material)
                        .toString();
        var field = new Authorization(credentialName, value);
        authorization = field;
        request.addHeader(field);
    }

    void clearAuthorization() {
        var field = authorization;
        if (field != null) {
            field.clear();
            authorization = null;
            request.removeHeader(field);
        }
    }

    @Override
    protected void add(String name, String checkedValue) {
        request.addHeader(name, checkedValue);
    }

    @Override
    public void sendRequest(RequestChannel channel, HttpContext context) throws HttpException, IOException {
        channel.sendRequest(request, body, context);
    }

    @Override
    public int available() {
        return body == null ? 0 : body.available();
    }

    @Override
    public void produce(DataStreamChannel channel) throws IOException {
        if (body != null) {
            body.produce(channel);
        }
    }

    @Override
    public boolean isRepeatable() {
        return body == null;
    }

    @Override
    public void failed(Exception failure) {}

    @Override
    public void releaseResources() {}

    // HttpClient copies the request but shares the header object.
    private static final class Authorization implements Header {
        private final String name;
        private volatile @Nullable String value;

        private Authorization(String name, String value) {
            this.name = name;
            this.value = value;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getValue() {
            var current = value;
            if (current == null) {
                throw new IllegalStateException("Credential handoff closed");
            }
            return current;
        }

        @Override
        public boolean isSensitive() {
            return true;
        }

        void clear() {
            value = null;
        }

        @Override
        public String toString() {
            return "[redacted]";
        }
    }

    private static final class Entity implements AsyncEntityProducer {

        private final ByteBuffer bytes;
        private final int length;

        private Entity(Bytes bytes) {
            this.bytes = bytes.asReadOnlyBuffer();
            length = bytes.size();
        }

        @Override
        public int available() {
            return bytes.remaining();
        }

        @Override
        public void produce(DataStreamChannel channel) throws IOException {
            channel.write(bytes);
            if (!bytes.hasRemaining()) {
                channel.endStream();
            }
        }

        @Override
        public long getContentLength() {
            return length;
        }

        @Override
        public @Nullable String getContentType() {
            return null;
        }

        @Override
        public @Nullable String getContentEncoding() {
            return null;
        }

        @Override
        public boolean isChunked() {
            return false;
        }

        @Override
        public Set<String> getTrailerNames() {
            return Set.of();
        }

        @Override
        public boolean isRepeatable() {
            return false;
        }

        @Override
        public void failed(Exception failure) {}

        @Override
        public void releaseResources() {}
    }
}
