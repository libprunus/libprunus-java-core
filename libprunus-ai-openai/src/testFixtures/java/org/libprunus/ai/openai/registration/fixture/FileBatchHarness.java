package org.libprunus.ai.openai.registration.fixture;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.BATCH_ROUTE;
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.DESTINATION;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.LargeResponsePermits;
import org.libprunus.ai.admission.PermitResult;
import org.libprunus.ai.admission.SendCapacityPool;
import org.libprunus.ai.batch.BatchClient;
import org.libprunus.ai.batch.BatchClientAssembly;
import org.libprunus.ai.batch.BatchOptions;
import org.libprunus.ai.batch.fixture.BatchAuthorityFixture;
import org.libprunus.ai.catalog.ModelCatalog;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.client.fixture.ClientWindow;
import org.libprunus.ai.client.fixture.ModelPeer;
import org.libprunus.ai.client.fixture.PeerScript;
import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.CancellationSignal;
import org.libprunus.ai.clock.fixture.ControlledWindow;
import org.libprunus.ai.openai.registration.OpenAi;
import org.libprunus.ai.openai.responses.fixture.ResponsesRegistration;
import org.libprunus.ai.protocol.ProtocolCompiler;
import org.libprunus.ai.protocol.ProtocolTransport;
import org.libprunus.ai.protocol.ProtocolTransportFactory;
import org.libprunus.ai.protocol.PublishedProtocolProvider;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.core.bytes.Bytes;

public final class FileBatchHarness implements AutoCloseable {
    private final PeerScript script = new PeerScript();
    private final ModelPeer peer;
    private final BatchAuthorityFixture authority;
    private final ModelRegistration model;
    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(2);
    private final ProtocolTransport transport;
    private final BatchClient client;

    public FileBatchHarness() {
        try {
            peer = ModelPeer.onLoopback(script);
        } catch (Throwable failure) {
            scheduler.shutdownNow();
            throw failure;
        }
        @Nullable ProtocolTransport opened = null;
        try {
            var reception =
                    ReceptionLimits.builder().recordBytes(8192).records(12).build();
            var published = FileBatchFixture.registration(BATCH_ROUTE, Optional.empty());
            var local = new ResponsesRegistration();
            local.origin = peer.origin();
            var peerEndpoint = local.endpoint(DESTINATION);
            model = published.model();
            var clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
            authority = new BatchAuthorityFixture(clock);
            var provider = OpenAi.protocols();
            var protocols = ProtocolCompiler.compile(List.of(provider), List.of(published), PROFILE);
            var catalog = ModelCatalog.assemble(
                    Map.of(model.identity().key(), model.identity()),
                    List.of(new ModelCatalog.Entry(
                            model,
                            DESTINATION,
                            ((PublishedProtocolProvider) provider).artifact(),
                            Bytes.copyOf(HexFormat.of().parseHex("a7".repeat(32))))),
                    PROFILE,
                    protocols.namingLimits());
            var endpoint = TransportConfiguration.Endpoint.builder(PROFILE)
                    .registration(peerEndpoint)
                    .receptionProfiles(model.routes().values().stream()
                            .map(route -> route.transport().reception())
                            .toList())
                    .build();
            var permits = new LargeResponsePermits() {
                @Override
                public long thresholdBytes() {
                    return Long.MAX_VALUE;
                }

                @Override
                public PermitResult acquire(CallWindow window, CancellationSignal cancellation) {
                    throw new AssertionError("Unexpected large response");
                }
            };
            var configuration = TransportConfiguration.builder(PROFILE)
                    .endpoints(List.of(endpoint))
                    .capacity(SendCapacityPool.create(1))
                    .largeResponsePermits(permits)
                    .utc(clock)
                    .monotonicTime(() -> 0L)
                    .scheduler(scheduler)
                    .build();
            opened = ServiceLoader.load(ProtocolTransportFactory.class)
                    .findFirst()
                    .orElseThrow()
                    .open(configuration);
            transport = opened;
            client = new BatchClientAssembly(
                            catalog,
                            protocols,
                            configuration,
                            transport,
                            new BatchClientAssembly.Authorities(authority, authority),
                            clock)
                    .open();
        } catch (Throwable failure) {
            releaseAfterFailure(opened, failure);
            throw failure;
        }
    }

    private void releaseAfterFailure(@Nullable ProtocolTransport opened, Throwable failure) {
        try {
            if (opened != null) {
                opened.close();
            }
        } catch (Throwable closing) {
            failure.addSuppressed(closing);
        }
        try {
            peer.close();
        } catch (Throwable closing) {
            failure.addSuppressed(closing);
        }
        scheduler.shutdownNow();
    }

    public ModelPeer peer() {
        return peer;
    }

    public PeerScript script() {
        return script;
    }

    public BatchAuthorityFixture authority() {
        return authority;
    }

    public ModelRegistration model() {
        return model;
    }

    public BatchClient client() {
        return client;
    }

    public BatchOptions options() {
        return BatchOptions.builder()
                .window(ControlledWindow.starting(ClientWindow.WAIT, () -> 0L))
                .build();
    }

    @Override
    public void close() {
        var failure = attempt(transport::close, null);
        failure = attempt(peer::close, failure);
        failure = attempt(script::requireNoUnscripted, failure);
        failure = attempt(this::stopScheduler, failure);
        if (failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (failure instanceof Error error) {
            throw error;
        }
    }

    private void stopScheduler() {
        scheduler.shutdownNow();
        try {
            if (!scheduler.awaitTermination(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new AssertionError("Batch harness scheduler did not terminate");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while stopping the batch harness", interrupted);
        }
    }

    private static @Nullable Throwable attempt(Runnable step, @Nullable Throwable earlier) {
        try {
            step.run();
            return earlier;
        } catch (RuntimeException | Error failure) {
            if (earlier == null) {
                return failure;
            }
            earlier.addSuppressed(failure);
            return earlier;
        }
    }
}
