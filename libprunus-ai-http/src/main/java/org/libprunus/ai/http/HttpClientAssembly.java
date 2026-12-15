package org.libprunus.ai.http;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.impl.async.HttpAsyncClientBuilder;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.client5.http.ssl.HostnameVerificationPolicy;
import org.apache.hc.client5.http.ssl.HttpsSupport;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.config.CharCodingConfig;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.http2.HttpVersionPolicy;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.protocol.TransportAssembly;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.ai.protocol.TransportConfiguration.Endpoint;

final class HttpClientAssembly {

    private final TransportConfiguration configuration;
    private final Map<DestinationBinding, BoundEndpoint> endpoints;
    private final List<CloseableHttpAsyncClient> clients;
    private final HttpWorkers workers;
    private final ExecutorService permitWaiters;
    private final long largeResponseThreshold;
    private volatile boolean resourcesClosed;

    private HttpClientAssembly(
            TransportConfiguration configuration,
            Map<DestinationBinding, BoundEndpoint> endpoints,
            List<CloseableHttpAsyncClient> clients,
            HttpWorkers workers,
            long largeResponseThreshold) {
        this.configuration = configuration;
        this.endpoints = endpoints;
        this.clients = clients;
        this.workers = workers;
        this.largeResponseThreshold = largeResponseThreshold;
        permitWaiters = Executors.newVirtualThreadPerTaskExecutor();
    }

    static HttpClientAssembly open(TransportConfiguration configuration) {
        List<CloseableHttpAsyncClient> clients = List.of();
        try {
            clients = new ArrayList<>();
            Map<DestinationBinding, BoundEndpoint> endpoints = new HashMap<>();
            var workers = new HttpWorkers();
            long threshold = TransportAssembly.validate(configuration);
            Map<ClientPolicy, List<Endpoint>> groups = new LinkedHashMap<>();
            for (Endpoint endpoint : configuration.endpoints()) {
                var destination = endpoint.registration().destination();
                var endpointTls = endpoint.tlsContext().map(context -> new EndpointTls(destination, context));
                ClientPolicy policy = new ClientPolicy(
                        endpoint.registration().proxy().map(target -> target.address()),
                        endpoint.registration().connectTimeout(),
                        endpointTls);
                groups.computeIfAbsent(policy, unused -> new ArrayList<>()).add(endpoint);
            }
            for (var group : groups.entrySet()) {
                List<Endpoint> entries = group.getValue();
                int maximumFields = 0;
                int maximumLine = Http1Config.DEFAULT.getMaxLineLength();
                for (Endpoint endpoint : entries) {
                    maximumFields = Math.max(maximumFields, endpoint.maximumHeaderCount());
                    maximumLine = Math.max(maximumLine, endpoint.maximumHeaderBytes());
                }
                Http1Config parser = Http1Config.custom()
                        .setBufferSize(HttpResponseConsumer.RECEIVE_CREDIT)
                        .setInitialWindowSize(HttpResponseConsumer.RECEIVE_CREDIT)
                        .setMaxHeaderCount(maximumFields)
                        .setMaxLineLength(maximumLine)
                        .build();
                CloseableHttpAsyncClient client = create(group.getKey(), parser, workers);
                clients.add(client);
                client.start();
                for (Endpoint endpoint : entries) {
                    URI origin = endpoint.registration().origin();
                    var host = new HttpHost(origin.getScheme(), origin.getHost(), origin.getPort());
                    var binding = new BoundEndpoint(endpoint, client, host, maximumFields, maximumLine);
                    endpoints.put(endpoint.registration().destination(), binding);
                }
            }
            return new HttpClientAssembly(
                    configuration, Map.copyOf(endpoints), List.copyOf(clients), workers, threshold);
        } catch (RuntimeException | Error failure) {
            try {
                closeClients(clients);
            } finally {
                TransportAssembly.closeInputs(configuration);
            }
            if (failure instanceof RuntimeException runtime) {
                throw TransportAssembly.failure(runtime);
            }
            throw failure;
        }
    }

    private static CloseableHttpAsyncClient create(ClientPolicy policy, Http1Config parser, HttpWorkers workers) {
        HttpAsyncClientBuilder builder = HttpAsyncClientBuilder.create()
                .setIoSessionDecorator(session -> session)
                .setIoReactorExceptionCallback(failure -> RuleRefusal.record(RefusalRule.FAILED, "model transport"))
                .setThreadFactory(workers)
                .disableAutomaticRetries()
                .disableRedirectHandling()
                .disableAuthCaching()
                .disableCookieManagement()
                .disableConnectionState()
                .disableContentCompression()
                .setHttp1Config(parser)
                .setCharCodingConfig(
                        CharCodingConfig.custom().setCharset(ISO_8859_1).build())
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setAuthenticationEnabled(false)
                        .setProtocolUpgradeEnabled(false)
                        .setHardCancellationEnabled(true)
                        .build())
                .addExecInterceptorLast("track-connected-endpoint", (request, entity, scope, chain, callback) -> {
                    var exchange = ((HttpExchange.Context) scope.clientContext).exchange;
                    synchronized (exchange) {
                        exchange.attachConnectedRuntime(scope.execRuntime);
                        chain.proceed(request, entity, scope, callback);
                    }
                })
                .addRequestInterceptorLast(new PreWriteAuthorization());
        policy.proxy().map(HttpClientAssembly::proxyHost).ifPresent(builder::setProxy);
        ClientTlsStrategyBuilder tls = ClientTlsStrategyBuilder.create();
        policy.endpointTls()
                .ifPresent(trust -> tls.setSslContext(trust.context())
                        .setHostVerificationPolicy(HostnameVerificationPolicy.BOTH)
                        .setHostnameVerifier(HttpsSupport.getDefaultHostnameVerifier()));
        var manager = PoolingAsyncClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.of(policy.connectTimeout()))
                        .build())
                .setDefaultTlsConfig(TlsConfig.custom()
                        .setVersionPolicy(HttpVersionPolicy.FORCE_HTTP_1)
                        .build())
                .setTlsStrategy(tls.buildAsync())
                .build();
        try {
            return builder.setConnectionManager(manager).build();
        } catch (RuntimeException | Error failure) {
            manager.close(CloseMode.IMMEDIATE);
            throw failure;
        }
    }

    private static HttpHost proxyHost(InetSocketAddress proxy) {
        return new HttpHost("http", proxy.getAddress(), proxy.getHostString(), proxy.getPort());
    }

    TransportConfiguration configuration() {
        return configuration;
    }

    long largeResponseThreshold() {
        return largeResponseThreshold;
    }

    Future<?> waitForResponsePermit(Runnable action) {
        return permitWaiters.submit(action);
    }

    @Nullable
    BoundEndpoint endpoint(DestinationBinding destination) {
        return endpoints.get(destination);
    }

    void close() {
        try {
            closeClients(clients);
        } finally {
            permitWaiters.shutdown();
            TransportAssembly.closeInputs(configuration);
            resourcesClosed = true;
        }
    }

    void awaitWorkers() throws InterruptedException {
        var timeout = configuration.bounds().publicationCloseTimeout();
        long entered = System.nanoTime();
        workers.await(timeout);
        long remaining = timeout.toNanos() - (System.nanoTime() - entered);
        if (remaining > 0) {
            permitWaiters.awaitTermination(remaining, NANOSECONDS);
        }
        remaining = timeout.toNanos() - (System.nanoTime() - entered);
        if (remaining > 0) {
            configuration.scheduler().awaitTermination(remaining, NANOSECONDS);
        }
    }

    boolean isTerminated() {
        return resourcesClosed
                && workers.stopped()
                && permitWaiters.isTerminated()
                && configuration.scheduler().isTerminated();
    }

    private static void closeClients(List<CloseableHttpAsyncClient> clients) {
        for (CloseableHttpAsyncClient client : clients.reversed()) {
            TransportAssembly.closeClient(() -> client.close(CloseMode.GRACEFUL));
        }
    }

    record BoundEndpoint(
            Endpoint endpoint, CloseableHttpAsyncClient client, HttpHost host, int maximumFields, int maximumLine) {}

    private record ClientPolicy(
            Optional<InetSocketAddress> proxy, java.time.Duration connectTimeout, Optional<EndpointTls> endpointTls) {}

    private record EndpointTls(DestinationBinding endpoint, SSLContext context) {}
}
