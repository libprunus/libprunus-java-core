package org.libprunus.ai.routing;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.RequestSyntax;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum;
import org.libprunus.ai.identity.CacheDomain;
import org.libprunus.ai.identity.CredentialSourceId;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.QuotaDomain;
import org.libprunus.ai.identity.SendDomain;
import org.libprunus.ai.identity.region.OriginalRegion;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.text.Utf8;

public final class EndpointRegistration {

    private static final BoundRefusal ORIGIN_LENGTH = BoundRefusal.withMessage(
            DEFAULT, RefusalRule.UTF16_LENGTH_LIMIT, "Endpoint origin exceeds the length limit");
    private static final Pattern IPV4_LITERAL = Pattern.compile("[0-9]+(?:\\.[0-9]+){0,3}");

    private static final Pattern ENCODED_CONTROL = Pattern.compile("%(?:[01][0-9A-Fa-f]|7[Ff])");

    private static final int DEFAULT_ORIGIN_LENGTH = 2_048;

    private final DestinationBinding destination;
    private final URI origin;
    private final String region;
    private final SendDomain sendDomain;
    private final QuotaDomain quotaDomain;
    private final CacheDomain cacheDomain;
    private final Optional<ProxyTarget> proxy;
    private final Optional<CredentialSourceId> credentialSource;
    private final EndpointAuthentication authentication;
    private final boolean protocolAuthentication;
    private final CacheIsolation isolation;
    private final Duration connectTimeout;

    private EndpointRegistration(Builder builder) {
        destination = BuilderLifecycle.requireValue(builder.destination, "destination", DEFAULT);
        origin = BuilderLifecycle.requireValue(builder.origin, "origin", DEFAULT);
        region = BuilderLifecycle.requireValue(builder.region, "region", DEFAULT);
        sendDomain = BuilderLifecycle.requireValue(builder.sendDomain, "send domain", DEFAULT);
        quotaDomain = BuilderLifecycle.requireValue(builder.quotaDomain, "quota domain", DEFAULT);
        cacheDomain = BuilderLifecycle.requireValue(builder.cacheDomain, "cache domain", DEFAULT);
        proxy = builder.proxy;
        isolation = BuilderLifecycle.requireValue(builder.isolation, "cache isolation", DEFAULT);
        connectTimeout = BuilderLifecycle.requireValue(builder.connectTimeout, "connect timeout", DEFAULT);

        credentialSource = builder.credentialSource;
        protocolAuthentication = builder.authentication == null;
        authentication = builder.authentication != null ? builder.authentication : EndpointAuthentication.bearer();
        DEFAULT.requireCondition(
                authentication.requiresCredential() == credentialSource.isPresent(),
                "endpoint authentication",
                RefusalRule.BINDING,
                "Authentication and credential source differ");
        if (authentication instanceof EndpointAuthentication.RawHeader raw) {
            RequestSyntax.requireHeaderName(raw.name(), builder.headerFieldBytes);
            DEFAULT.requireCondition(
                    !RequestSyntax.isOwnedRequestField(raw.name())
                            || "Authorization".equalsIgnoreCase(raw.name())
                            || "x-api-key".equalsIgnoreCase(raw.name()),
                    "credential header",
                    RefusalRule.CONSTRAINT,
                    "Request field is owned by transport");
        }
        OriginalRegion.requireValid(region, builder.regionLength);
        validateOrigin(builder.originLength);
        DurationBounds.requireDurationInNanos(
                connectTimeout, "connect timeout", DurationMinimum.POSITIVE, DurationDiagnostic.SUBJECT_DERIVED);
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public DestinationBinding destination() {
        return destination;
    }

    public URI origin() {
        return origin;
    }

    public Optional<ProxyTarget> proxy() {
        return proxy;
    }

    public String region() {
        return region;
    }

    public EndpointAuthentication authentication() {
        return authentication;
    }

    public boolean usesProtocolAuthentication() {
        return protocolAuthentication;
    }

    public Optional<CredentialSourceId> credentialSource() {
        return credentialSource;
    }

    public SendDomain sendDomain() {
        return sendDomain;
    }

    public QuotaDomain quotaDomain() {
        return quotaDomain;
    }

    public CacheDomain cacheDomain() {
        return cacheDomain;
    }

    public CacheIsolation isolation() {
        return isolation;
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    @Override
    public String toString() {
        return "EndpointRegistration";
    }

    private void validateOrigin(int originLength) {
        ConstructionBounds.requireUtf16Length(origin.toString(), originLength, "endpoint origin", ORIGIN_LENGTH);
        String scheme = origin.getScheme();
        String host = origin.getHost();
        String authority = origin.getRawAuthority();
        String path = origin.getRawPath();
        if (scheme == null
                || host == null
                || authority.endsWith(":")
                || origin.getUserInfo() != null
                || origin.getRawQuery() != null
                || origin.getRawFragment() != null
                || path.startsWith("//")
                || ENCODED_CONTROL.matcher(path).find()
                || RequestSyntax.hasDotSegment(path)
                || !Utf8.isWellFormed(path)
                || origin.getPort() == 0
                || origin.getPort() > 65535) {
            throw RuleRefusal.refused(
                    RefusalRule.INVALID_SYNTAX,
                    "endpoint origin",
                    new IllegalArgumentException("Invalid endpoint origin"));
        }

        switch (scheme.toLowerCase(Locale.ROOT)) {
            case "http", "https" -> validateLiteral(host);
            default ->
                throw RuleRefusal.refused(
                        RefusalRule.SCHEME,
                        "endpoint origin",
                        new IllegalArgumentException("Unsupported endpoint origin scheme"));
        }
    }

    private static void validateLiteral(String host) {
        String literal;
        if (host.startsWith("[")) {
            int scope = host.indexOf('%');
            literal = host.substring(1, scope >= 0 ? scope : host.length() - 1);
        } else if (IPV4_LITERAL.matcher(host).matches()) {
            literal = host;
        } else {
            return;
        }
        try {
            InetAddress.ofLiteral(literal);
        } catch (IllegalArgumentException failure) {
            throw RuleRefusal.refused(
                    RefusalRule.LITERAL_SYNTAX,
                    "endpoint origin",
                    new IllegalArgumentException("Invalid endpoint address literal"));
        }
    }

    public static final class Builder {

        private static final String NULL_FIELD = "Endpoint" + BuilderLifecycle.NULL_FIELD_MESSAGE_SUFFIX;

        private final int regionLength;
        private final int headerFieldBytes;
        private @Nullable EndpointAuthentication authentication;
        private int originLength = DEFAULT_ORIGIN_LENGTH;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private Optional<DestinationBinding> destination = Optional.empty();
        private Optional<URI> origin = Optional.empty();
        private Optional<String> region = Optional.empty();
        private Optional<SendDomain> sendDomain = Optional.empty();
        private Optional<QuotaDomain> quotaDomain = Optional.empty();
        private Optional<CacheDomain> cacheDomain = Optional.empty();
        private Optional<ProxyTarget> proxy = Optional.empty();
        private Optional<CredentialSourceId> credentialSource = Optional.empty();
        private Optional<CacheIsolation> isolation = Optional.empty();
        private Optional<Duration> connectTimeout = Optional.empty();

        private Builder(ConstructionBounds bounds) {
            regionLength = bounds.regionLength();
            headerFieldBytes = bounds.headerFieldBytes();
        }

        public Builder authentication(EndpointAuthentication value) {
            authentication = BuilderLifecycle.require(value, "endpoint authentication", DEFAULT, NULL_FIELD);
            return this;
        }

        public Builder destination(DestinationBinding value) {
            destination = BuilderLifecycle.supplied(value, "destination", NULL_FIELD);
            return this;
        }

        public Builder origin(URI value) {
            origin = BuilderLifecycle.supplied(value, "origin", NULL_FIELD);
            return this;
        }

        public Builder region(String value) {
            region = BuilderLifecycle.supplied(value, "region", NULL_FIELD);
            return this;
        }

        public Builder sendDomain(SendDomain value) {
            sendDomain = BuilderLifecycle.supplied(value, "send domain", NULL_FIELD);
            return this;
        }

        public Builder quotaDomain(QuotaDomain value) {
            quotaDomain = BuilderLifecycle.supplied(value, "quota domain", NULL_FIELD);
            return this;
        }

        public Builder cacheDomain(CacheDomain value) {
            cacheDomain = BuilderLifecycle.supplied(value, "cache domain", NULL_FIELD);
            return this;
        }

        public Builder proxy(ProxyTarget value) {
            proxy = BuilderLifecycle.supplied(value, "proxy", NULL_FIELD);
            return this;
        }

        public Builder credentialSource(CredentialSourceId value) {
            credentialSource = BuilderLifecycle.supplied(value, "credential source", NULL_FIELD);
            return this;
        }

        public Builder isolation(CacheIsolation value) {
            isolation = BuilderLifecycle.supplied(value, "cache isolation", NULL_FIELD);
            return this;
        }

        public Builder connectTimeout(Duration value) {
            connectTimeout = BuilderLifecycle.supplied(value, "connect timeout", NULL_FIELD);
            return this;
        }

        public Builder originLength(int value) {
            DEFAULT.requirePositive(value, "endpoint origin length");
            originLength = value;
            return this;
        }

        public EndpointRegistration build() {
            lifecycle.consume(DEFAULT, "endpoint registration");
            return new EndpointRegistration(this);
        }
    }
}
