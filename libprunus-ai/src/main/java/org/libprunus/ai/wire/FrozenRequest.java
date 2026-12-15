package org.libprunus.ai.wire;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.WIRE_ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.ConstructionBounds.requireUtf16Length;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.Validation.WIRE;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.RequestSyntax;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.text.Utf8;

@NotApi
public final class FrozenRequest {

    private static final String INVALID_PATH = "Invalid request path";
    private static final BoundRefusal REQUEST_TARGET_BYTES =
            BoundRefusal.withMessage(WIRE, RefusalRule.LIMIT_EXCEEDED, "Request target exceeds the byte limit");

    public enum Authentication {
        BEARER,
        API_KEY
    }

    private final Authentication authentication;
    private final HttpMethod method;
    private final String path;
    private final int targetBytes;
    private final List<Header> headers;
    private final Bytes body;

    private static final int DEFAULT_TARGET_BYTES = 8_192;
    private static final int DEFAULT_HEADER_BYTES = 32_768;
    private static final int HEADER_FRAMING_BYTES = 4;
    private static final String PATH_CHARACTER = "[A-Za-z0-9._~!$&'()*+,;=:@/-]|%[0-9A-Fa-f]{2}";
    private static final Pattern ORIGIN_PATH =
            Pattern.compile("/(?!/)(?:" + PATH_CHARACTER + ")*+(?:\\?(?:" + PATH_CHARACTER + "|\\?)*+)?");

    public FrozenRequest(HttpMethod method, String path, List<Header> headers, Bytes body) {
        authentication = Authentication.BEARER;
        this.method = BuilderLifecycle.require(method, "http method", WIRE);
        this.path = BuilderLifecycle.require(path, "request target", WIRE);
        List<Header> requiredHeaders = BuilderLifecycle.require(headers, "request headers", WIRE, PLURAL);
        this.body = BuilderLifecycle.require(body, "request body", WIRE);
        targetBytes = DEFAULT_TARGET_BYTES;
        validatePath(path, targetBytes);
        this.headers = validateHeaders(requiredHeaders, PROFILE, DEFAULT_HEADER_BYTES);
    }

    private FrozenRequest(Builder builder) {
        authentication = builder.authentication;
        method = BuilderLifecycle.require(builder.method, "http method", WIRE);
        path = BuilderLifecycle.require(builder.path, "request target", WIRE);
        List<Header> requiredHeaders = BuilderLifecycle.require(builder.headers, "request headers", WIRE, PLURAL);
        body = BuilderLifecycle.require(builder.body, "request body", WIRE);
        targetBytes = builder.targetBytes;
        validatePath(path, targetBytes);
        headers = validateHeaders(requiredHeaders, builder.bounds, builder.headerBytes);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    private static void validatePath(String path, int targetBytes) {
        requireUtf16Length(path, targetBytes, "request target", REQUEST_TARGET_BYTES);
        if (!ORIGIN_PATH.matcher(path).matches() || hasDotSegment(path)) {
            throw WIRE.invalid(RefusalRule.INVALID_SYNTAX, "request target", INVALID_PATH);
        }
    }

    public static boolean hasDotSegment(String target) {
        return RequestSyntax.hasDotSegment(target);
    }

    /**
     * Only the HTTP transport joins the registered origin path to the request path at dispatch.
     * The combined target must fit the request target byte limit.
     */
    public String requestTarget(URI origin) {
        String base = origin.getRawPath();
        if (base.isEmpty() || base.equals("/")) return path;
        int end = base.endsWith("/") ? base.length() - 1 : base.length();
        long size = path.length();
        boolean ascii = true;
        for (int index = 0; index < end; ) {
            int scalar = base.codePointAt(index);
            if (scalar < 0x80) {
                size++;
            } else {
                ascii = false;
                size += 3L * Utf8.width(scalar);
            }
            if (size > targetBytes) throw REQUEST_TARGET_BYTES.exceeded("request target");
            index += Character.charCount(scalar);
        }
        var target = new StringBuilder((int) size);
        if (ascii) {
            target.append(base, 0, end);
        } else {
            var hex = HexFormat.of().withUpperCase();
            for (byte octet : base.substring(0, end).getBytes(StandardCharsets.UTF_8)) {
                if (octet >= 0) target.append((char) octet);
                else target.append('%').append(hex.toHexDigits(octet));
            }
        }
        String joined = target.append(path).toString();
        validatePath(joined, targetBytes);
        return joined;
    }

    public Authentication authentication() {
        return authentication;
    }

    public HttpMethod method() {
        return method;
    }

    public String path() {
        return path;
    }

    public List<Header> headers() {
        return headers;
    }

    public Bytes body() {
        return body;
    }

    public void requireTransportHeaders(ConstructionBounds bounds) {
        requireItemCount(headers.size(), "header count", bounds.items(), WIRE_ITEM_COUNT);
        for (Header header : headers) {
            header.requirePublicRequestField(bounds.headerFieldBytes());
        }
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof FrozenRequest value
                && authentication == value.authentication
                && method == value.method
                && path.equals(value.path)
                && headers.equals(value.headers)
                && body.equals(value.body);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * (31 * method.hashCode() + path.hashCode()) + headers.hashCode()) + body.hashCode();
    }

    @Override
    public String toString() {
        return "FrozenRequest[method=" + method + ", bodyBytes=" + body.size() + "]";
    }

    private static List<Header> validateHeaders(List<Header> headers, ConstructionBounds bounds, int headerBytes) {
        requireItemCount(headers.size(), "header count", bounds.items(), WIRE_ITEM_COUNT);
        headers = WIRE.copyOf(headers, "request headers");
        Set<String> seen = new HashSet<>();
        String previous = "";
        long remaining = headerBytes;
        for (Header header : headers) {
            remaining -= (long) header.name().length() + header.value().length() + HEADER_FRAMING_BYTES;
            if (remaining < 0) {
                WIRE.logRefusal(RefusalRule.LIMIT_EXCEEDED, "header block bytes");
                throw new IllegalArgumentException("Header block exceeds the byte limit");
            }
            header.requirePublicRequestField(bounds.headerFieldBytes());
            String name = header.name();
            if (!name.equalsIgnoreCase(previous)) {
                if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                    WIRE.logRefusal(RefusalRule.INTERLEAVED_REPEATED_FIELD, "header grouping");
                    throw new IllegalArgumentException("Repeated header is interleaved");
                }
                previous = name;
            }
        }
        return headers;
    }

    @NotApi
    public static final class Builder {

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private int targetBytes = DEFAULT_TARGET_BYTES;
        private int headerBytes = DEFAULT_HEADER_BYTES;
        private Authentication authentication = Authentication.BEARER;
        private @Nullable HttpMethod method;
        private @Nullable String path;
        private @Nullable List<Header> headers;
        private @Nullable Bytes body;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder authentication(Authentication value) {
            authentication = BuilderLifecycle.require(value, "authentication", WIRE);
            return this;
        }

        public Builder method(HttpMethod value) {
            method = value;
            return this;
        }

        public Builder path(String value) {
            path = value;
            return this;
        }

        public Builder headers(List<Header> value) {
            headers = value;
            return this;
        }

        public Builder body(Bytes value) {
            body = value;
            return this;
        }

        public Builder targetBytes(int value) {
            DEFAULT.requirePositive(value, "request target bytes");
            targetBytes = value;
            return this;
        }

        public Builder headerBytes(int value) {
            DEFAULT.requirePositive(value, "header block bytes");
            headerBytes = value;
            return this;
        }

        public FrozenRequest build() {
            lifecycle.consume(WIRE, "frozen request");
            return new FrozenRequest(this);
        }
    }
}
