package org.libprunus.ai.http.fixture

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.clock.CancellationSignal.none
import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT

import java.security.KeyStore
import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.LongSupplier
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.client.fixture.LoopbackTls
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.*
import org.libprunus.ai.protocol.*
import org.libprunus.ai.routing.CacheIsolation
import org.libprunus.ai.routing.EndpointAuthentication
import org.libprunus.ai.routing.EndpointRegistration
import org.libprunus.ai.routing.ProxyTarget
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.ai.wire.Header
import org.libprunus.ai.wire.HttpMethod
import org.libprunus.ai.wire.ReceiveBoundary
import org.libprunus.core.bytes.Bytes
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import org.spockframework.mock.IDefaultResponse
import org.spockframework.mock.IMockInvocation
import spock.mock.DetachedMockFactory

final class HttpTransportTestData implements AutoCloseable {
    final ConstructionBounds bounds
    final HttpPeer peer
    final TransportTestScheduler time = new TransportTestScheduler()
    final SendCapacityPool capacity = SendCapacityPool.create(1)
    final ReceptionLimits limit = ReceptionLimits.builder().build()
    final DestinationBinding destination = new DestinationBinding(
        new EndpointId('local-endpoint'), new ReceiverId('local-receiver'), new AccountId('local-account'))
    final List<TransportExchange.ResponseHead> heads = new CopyOnWriteArrayList<>()
    final List<ReceiveBoundary.ReceivedRecord> records = new CopyOnWriteArrayList<>()
    private final List<AutoCloseable> resources = []
    final AtomicInteger borrowCount = new AtomicInteger()
    private final CacheDomain cache = new CacheDomain('local-cache')
    private final QuotaDomain quota = new QuotaDomain('local-quota')
    private final AtomicInteger exchanges = new AtomicInteger()

    HttpTransportTestData(ConstructionBounds bounds = transportBounds().build(), HttpPeer peer = new HttpPeer()) {
        this.bounds = bounds
        this.peer = peer
    }

    static ConstructionBounds.Builder transportBounds() {
        ConstructionBounds.builder().publicationCloseTimeout(BUDGET.dividedBy(2))
    }

    static ProtocolTransportFactory factory() {
        ServiceLoader.load(ProtocolTransportFactory).findFirst().orElseThrow()
    }

    EndpointRegistration registration(Map options = [:]) {
        def builder = EndpointRegistration.builder(bounds)
            .destination(options.getOrDefault('destination', destination))
            .origin(options.getOrDefault('origin', peer.origin()))
            .region('local').sendDomain(new SendDomain('local-send'))
            .quotaDomain(options.getOrDefault('quota', quota)).cacheDomain(options.getOrDefault('cache', cache))
            .isolation(CacheIsolation.SHARED).connectTimeout(options.getOrDefault('connectTimeout', BUDGET))
        if (options.proxy) {
            builder.proxy(new ProxyTarget(options.proxy as InetSocketAddress))
        }
        if (options.credentials) {
            builder.credentialSource(new CredentialSourceId('local-source'))
        } else {
            builder.authentication(EndpointAuthentication.none())
        }
        builder.build()
    }

    TransportConfiguration.Endpoint endpoint(Map options) {
        def builder = TransportConfiguration.Endpoint.builder(bounds)
            .registration(options.getOrDefault('registration', registration()))
            .receptionProfiles(options.getOrDefault('profiles', [limit]))
        if (options.credentials) {
            builder.credentials(options.credentials as CredentialSource)
        }
        if (options.tlsTrust) {
            builder.tlsContext(LoopbackTls.clientContext(options.tlsTrust as KeyStore))
        }
        if (options.slotRegistration) {
            builder.slotRegistration(options.slotRegistration)
        }
        builder.build()
    }

    TransportConfiguration.Builder configuration(Map options = [:]) {
        def endpoints = options.containsKey('endpoints') ? options.endpoints : [endpoint(options)]
        def permits = options.permits ?: new DetachedMockFactory().Stub(defaultResponse: new IDefaultResponse() {
            @Override
            Object respond(IMockInvocation invocation) {
                if (invocation.method.name == 'thresholdBytes') {
                    return Long.MAX_VALUE
                }
                throw new IllegalStateException('Unexpected large response permit acquisition')
            }
        }, LargeResponsePermits)
        def builder = TransportConfiguration.builder(bounds)
            .endpoints(endpoints).capacity(options.getOrDefault('capacity', capacity)).largeResponsePermits(permits)
            .utc(options.getOrDefault('utc', time::instant as InstantSource) as InstantSource)
            .monotonicTime(time::nanoTime as LongSupplier).scheduler(time)
        if (options.trace) {
            builder.traceContextSource(options.trace as TransportConfiguration.TraceContextSource)
        }
        if (options.callPolicy) {
            builder.callPolicy(options.callPolicy as CallPolicy)
        }
        if (options.firstWrite) {
            builder.firstWriteObservation(options.firstWrite)
        }
        if (options.slotCoordinator) {
            builder.slotCoordinator(options.slotCoordinator)
        }
        builder
    }

    ProtocolTransport open(Map options = [:]) {
        def sender = factory().open(configuration(options).build())
        resources.add(sender)
        sender
    }

    CredentialSource publication(char[] borrowed, Closure onLoan = { CredentialUseResult.USED }) {
        { request, consumer ->
            borrowCount.incrementAndGet()
            def decision = onLoan.call()
            if (decision == CredentialUseResult.USED) {
                consumer.use(borrowed)
            } else {
                Arrays.fill(borrowed, Character.MIN_VALUE)
            }
            decision
        } as CredentialSource
    }

    TransportSubmission.OriginalAttempt original(Map options = [:]) {
        def sequence = exchanges.incrementAndGet()
        def builder = TransportSubmission.OriginalAttempt.builder(bounds)
            .exchange(new ExchangeId("local-exchange-${sequence}".toString()))
            .model(new ModelKey('local-proof'))
            .operation(options.getOrDefault('operation', AdmissionOperation.SINGLE))
            .destination(options.getOrDefault('destination', destination))
            .route(new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('local-processing')))
            .request(options.getOrDefault('request', request("/exchange-${sequence}")))
            .window(options.getOrDefault('window', ControlledWindow.starting(Duration.ofSeconds(30), time::nanoTime as LongSupplier)))
            .cancellation(options.getOrDefault('cancellation', none()))
        if (options.notAfter) {
            builder.notAfter(options.notAfter)
        }
        if (options.retryAfterInspection) {
            builder.retryAfterInspection(options.retryAfterInspection as TransportSubmission.RetryAfterInspection)
        }
        if (options.preExecute) {
            builder.preExecute(options.preExecute as TransportSubmission.PreExecute)
        }
        if (options.callPolicy) {
            builder.callValues(options.callPolicy as CallPolicy, options.callValues)
        }
        builder.build()
    }

    FrozenRequest request(String path, List<Header> fields = [], String body = '', HttpMethod method = HttpMethod.GET) {
        FrozenRequest.builder(bounds).method(method).path(path).headers(fields)
            .body(Bytes.copyOf(body.getBytes(UTF_8))).build()
    }

    TransportSubmission.Builder submission(Map options = [:], TransportSubmission.Ticket ticket) {
        def builder = TransportSubmission.builder(bounds).ticket(ticket)
            .reception(options.getOrDefault('reception', limit))
            .format(options.getOrDefault('format', ReceiveBoundary.Format.JSON))
            .response(options.getOrDefault('sink', sink()))
        if (options.authorization) {
            builder.connectionAuthorization(options.authorization as ConnectionAuthorization)
        }
        if (options.slot) {
            builder.slot(options.slot)
        }
        builder
    }

    TransportExchange.ResponseSink sink() {
        [
            head: { TransportExchange.ResponseHead head -> heads.add(head); ACCEPT },
            record: { ReceiveBoundary.ReceivedRecord record -> records.add(record); ACCEPT }
        ] as TransportExchange.ResponseSink
    }

    TransportExchange.Result send(Map options = [:], ProtocolTransport sender,
                                  TransportSubmission.OriginalAttempt original) {
        def ticket = sender.tryReserve(original).orElseThrow()
        await(sender.submit(submission(options, ticket).build()).completion().toCompletableFuture())
    }

    void closeAndDrain(ProtocolTransport sender) {
        closeWithinBudget(sender)
        peer.drain()
    }

    boolean capacityReturnedOnce() {
        def reservation = capacity.tryReserve().orElseThrow()
        try {
            capacity.tryReserve().isEmpty()
        } finally {
            reservation.close()
        }
    }

    @Override
    void close() {
        try {
            Throwable failure = null
            for (AutoCloseable resource : resources.asReversed()) {
                try {
                    closeWithinBudget(resource)
                } catch (Throwable cleanupFailure) {
                    if (failure == null) {
                        failure = cleanupFailure
                    } else {
                        failure.addSuppressed(cleanupFailure)
                    }
                }
            }
            if (failure != null) {
                throw failure
            }
        } finally {
            try {
                peer.close()
            } finally {
                time.close()
            }
        }
    }
}
