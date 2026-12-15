package org.libprunus.ai.http;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.EndpointDetails;
import org.apache.hc.core5.http.EntityDetails;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpRequestInterceptor;
import org.apache.hc.core5.http.ProtocolException;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.protocol.ConnectionAuthorization;
import org.libprunus.ai.protocol.ConnectionObservation;
import org.libprunus.ai.protocol.ConnectionObservation.ConnectionIdentity;

final class PreWriteAuthorization implements HttpRequestInterceptor {

    private final Map<EndpointDetails, ConnectionIdentity> connections = new WeakHashMap<>();

    @Override
    public void process(HttpRequest request, @Nullable EntityDetails entity, HttpContext context)
            throws ProtocolException {
        if ("CONNECT".equals(request.getMethod())) {
            return;
        }
        if (!(context instanceof HttpExchange.Context clientContext)) {
            return;
        }
        var exchange = clientContext.exchange;
        var authorization = exchange.submission().connectionAuthorization();
        if (authorization.isEmpty()) {
            requireEligible(exchange);
            return;
        }

        var selected = clientContext.getEndpointDetails();
        long priorRequests = selected == null ? -1 : selected.getRequestCount();
        var observation = observe(request, exchange, clientContext, selected);
        var decision = observation == null
                ? ConnectionAuthorization.Decision.UNAVAILABLE
                : authorize(exchange, authorization.get(), observation);
        if (decision != ConnectionAuthorization.Decision.ALLOW) {
            var refusal = decision == ConnectionAuthorization.Decision.DENY
                    ? ConnectionAuthorization.Refusal.DENIED
                    : ConnectionAuthorization.Refusal.UNAVAILABLE;
            exchange.recordAuthorityRefusal(refusal);
            throw new ProtocolException("Connection authorization refused");
        }
        if (clientContext.getEndpointDetails() != selected
                || Objects.requireNonNull(selected).getRequestCount() != priorRequests) {
            exchange.recordAuthorityRefusal(ConnectionAuthorization.Refusal.CONNECTION_CHANGED);
            throw new ProtocolException("Selected connection changed");
        }
        if (!exchange.writerEligible()) {
            throw new ProtocolException("Original request is no longer eligible");
        }
    }

    private static void requireEligible(HttpExchange exchange) throws ProtocolException {
        if (!exchange.writerEligible()) {
            throw new ProtocolException("Original request is no longer eligible");
        }
    }

    private @Nullable Observation observe(
            HttpRequest request, HttpExchange exchange, HttpClientContext context, @Nullable EndpointDetails selected) {
        if (selected == null
                || !(selected.getRemoteAddress() instanceof InetSocketAddress peer)
                || peer.getAddress() == null) {
            return null;
        }
        var route = context.getHttpRoute();
        if (route == null) {
            return null;
        }
        var original = exchange.original();
        var target = exchange.endpoint().host();
        int expected = effectivePort(target.getPort(), target.getSchemeName());
        if (!target.getHostName().equalsIgnoreCase(route.getTargetHost().getHostName())
                || effectivePort(route.getTargetHost().getPort(), target.getSchemeName()) != expected) {
            return null;
        }
        Optional<InetAddress> connected;
        Optional<InetSocketAddress> proxyTarget;
        var configuredProxy = exchange.endpoint().endpoint().registration().proxy();
        var routeProxy = route.getProxyHost();
        if (routeProxy == null) {
            if (configuredProxy.isPresent() || peer.getPort() != expected) {
                return null;
            }
            connected = Optional.of(peer.getAddress());
            proxyTarget = Optional.empty();
        } else {
            if (configuredProxy.isEmpty()) {
                return null;
            }
            var address = configuredProxy.orElseThrow().address();
            int proxyPort = effectivePort(routeProxy.getPort(), routeProxy.getSchemeName());
            if (!address.getHostString().equalsIgnoreCase(routeProxy.getHostName())
                    || address.getPort() != proxyPort
                    || peer.getPort() != proxyPort) {
                return null;
            }
            var authority = request.getAuthority();
            if (authority == null || !target.getHostName().equalsIgnoreCase(authority.getHostName())) {
                return null;
            }
            if (effectivePort(authority.getPort(), target.getSchemeName()) != expected) {
                return null;
            }
            connected = Optional.empty();
            proxyTarget = Optional.of(InetSocketAddress.createUnresolved(target.getHostName(), expected));
        }
        return new Observation(
                original.exchange(),
                original.destination(),
                connection(selected),
                new Resolution(peer, connected, proxyTarget));
    }

    private static int effectivePort(int port, String scheme) {
        if (port >= 0) {
            return port;
        }
        return "https".equals(scheme) ? 443 : 80;
    }

    private synchronized ConnectionIdentity connection(EndpointDetails selected) {
        return connections.computeIfAbsent(selected, unused -> new Connection());
    }

    private static ConnectionAuthorization.Decision authorize(
            HttpExchange exchange, ConnectionAuthorization authorization, ConnectionObservation observation) {
        var original = exchange.original();
        var decision = new FutureTask<>(() -> decide(authorization, observation));
        try (var _ = original.cancellation().onCancel(() -> decision.cancel(true))) {
            var remaining = original.window().remaining();
            var budget = remaining
                    .start()
                    .map(start -> SubmissionWindow.smaller(start, remaining.total()))
                    .orElse(remaining.total());
            if (!exchange.writerEligible() || budget.isZero()) {
                return ConnectionAuthorization.Decision.DENY;
            }
            Thread.startVirtualThread(decision);
            return decision.get(budget.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return ConnectionAuthorization.Decision.UNAVAILABLE;
        } catch (ExecutionException | TimeoutException | RuntimeException failed) {
            return ConnectionAuthorization.Decision.UNAVAILABLE;
        } finally {
            decision.cancel(true);
        }
    }

    private static ConnectionAuthorization.Decision decide(
            ConnectionAuthorization authorization, ConnectionObservation observation) {
        try {
            return switch (authorization.decide(observation)) {
                case ALLOW -> ConnectionAuthorization.Decision.ALLOW;
                case DENY -> ConnectionAuthorization.Decision.DENY;
                case UNAVAILABLE -> ConnectionAuthorization.Decision.UNAVAILABLE;
                case null -> ConnectionAuthorization.Decision.UNAVAILABLE;
            };
        } catch (RuntimeException failure) {
            return ConnectionAuthorization.Decision.UNAVAILABLE;
        }
    }

    private static final class Connection implements ConnectionIdentity {}

    private record Resolution(
            InetSocketAddress peer, Optional<InetAddress> resolvedAddress, Optional<InetSocketAddress> proxyTarget)
            implements ConnectionObservation.ResolutionObservation {

        @Override
        public String toString() {
            return "ConnectionResolution";
        }
    }

    private record Observation(
            ExchangeId exchange,
            DestinationBinding destination,
            ConnectionIdentity connection,
            ConnectionObservation.ResolutionObservation resolution)
            implements ConnectionObservation {

        @Override
        public String toString() {
            return "ConnectionObservation";
        }
    }
}
