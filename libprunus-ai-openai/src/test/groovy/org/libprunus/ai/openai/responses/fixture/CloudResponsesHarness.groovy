package org.libprunus.ai.openai.responses.fixture

import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.time.Clock
import java.util.function.LongSupplier
import java.util.function.UnaryOperator
import org.libprunus.ai.batch.BatchClient
import org.libprunus.ai.batch.fixture.BatchAuthorityFixture
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.client.CallResult
import org.libprunus.ai.client.FrozenCall
import org.libprunus.ai.client.ModelClient
import org.libprunus.ai.client.Preparation
import org.libprunus.ai.client.SendOptions
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.PeerScript
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.identity.CacheDomain
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.DescriptorId
import org.libprunus.ai.identity.ModelIdentity
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.ModelRevision
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.InstructionBindings
import org.libprunus.ai.request.RouteSelection
import org.libprunus.ai.routing.CachePartition
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.core.bytes.Bytes

/** Keeps the cloud origin and reaches the peer through the forward proxy, so an origin option is refused. */
final class CloudResponsesHarness implements AutoCloseable {
    static final Clock ATTEMPT_CLOCK = Clock.systemUTC()
    static final ModelIdentity IDENTITY =
        new ModelIdentity(new ModelKey('catalog'), new ModelRevision('current'), new DescriptorId('edition'))
    static final Map USAGE = [input_tokens: 12, input_tokens_details: [cached_tokens: 4], output_tokens: 2,
        output_tokens_details: [reasoning_tokens: 0], total_tokens: 14]

    final PeerScript script = new PeerScript()
    final ModelPeer peer = ModelPeer.proxying(new ResponsesRegistration().origin, script)
    final OperationRoute route
    private ModelClient client

    CloudResponsesHarness(Map options = [:]) {
        try {
            if (options.containsKey('origin')) {
                throw new IllegalArgumentException('The origin option is not supported: the harness keeps the cloud origin')
            }
            def delivery = options.delivery ?: Delivery.SINGLE
            route = new OperationRoute(Operation.GENERATE, delivery, new ProcessingId('selected'))
            def registration = ResponsesFixtures.registrationFor(route, options)
            def endpoint = new ResponsesRegistration(proxy: Optional.of(peer.proxyTarget()))
                .endpoint(ResponsesFixtures.DESTINATION)
            def builder = ModelClient.builder()
                .endpoint(endpoint).model(registration.model()).protocol(OpenAi.protocols())
                .instructions(InstructionBindings.of([options.installedInstruction ?: options.instruction ?: ResponsesFixtures.INSTRUCTION]))
                .tlsContext(ResponsesFixtures.DESTINATION.endpoint(), peer.tlsContext())
                .maximumConcurrentExchanges(1)
            if (options.frozenRequestBytes) {
                builder.frozenRequestBytes(options.frozenRequestBytes as int)
            }
            if (options.firstWriteObservation != null) {
                builder.firstWriteObservation(options.firstWriteObservation)
            }
            if (options.digest) {
                builder.scopedDigest(new CacheDomain('automatic'), { Bytes input ->
                    Bytes.copyOf(MessageDigest.getInstance('SHA-256').digest(input.toArray()))
                } as UnaryOperator)
            }
            if (options.batch) {
                def authority = new BatchAuthorityFixture(ATTEMPT_CLOCK)
                builder.batchAttempts(authority).batchReads(authority)
            }
            client = builder.build()
        } catch (Throwable failure) {
            try {
                peer.close()
            } catch (Throwable closing) {
                failure.addSuppressed(closing)
            }
            throw failure
        }
    }

    static CloudResponsesHarness openIn(Map options = [:], List<CloudResponsesHarness> registry) {
        def harness = new CloudResponsesHarness(options)
        registry << harness
        harness
    }

    ModelClient client() { client }

    BatchClient batches() { client.batches() }

    CallRequest request(Map options = [:]) {
        def selection = RouteSelection.builder().model(IDENTITY).processing(route.processing())
            .delivery(options.requestDelivery ?: route.delivery()).build()
        def cache = options.cache ?: CacheIntent.REUSE
        def builder = CallRequest.builder().route(selection).input(ResponsesFixtures.generation(options)).cache(cache)
        if (cache == CacheIntent.REUSE) {
            builder.partition(CachePartition.of(ResponsesFixtures.bytes(options.partition ?: 'fixture-partition')))
        }
        if (options.store != null) {
            builder.storeResponse(options.store as boolean)
        }
        builder.build()
    }

    Preparation prepare(Map options = [:]) {
        client.prepare(request(options))
    }

    CallResult send(Preparation preparation) {
        send(((Preparation.Prepared) preparation).call())
    }

    Preparation.Prepared prepared(Map options = [:]) {
        def preparation = prepare(options)
        assert preparation instanceof Preparation.Prepared: "The registered ${route.delivery()} route must freeze but was ${preparation}"
        (Preparation.Prepared) preparation
    }

    CallResult prepareAndSend(Map requestOptions = [:], Map sendOptions = [:]) {
        def builder = SendOptions.builder()
            .window(ControlledWindow.starting(ClientWindow.WAIT, { 0L } as LongSupplier))
        if (sendOptions.preview) {
            builder.preview(sendOptions.preview)
        }
        if (sendOptions.search) {
            builder.searchObserver(sendOptions.search)
        }
        if (sendOptions.cancellation) {
            builder.cancellation(sendOptions.cancellation)
        }
        if (sendOptions.citationDestination) {
            builder.citationDestination(sendOptions.citationDestination)
        }
        client.send(prepared(requestOptions).call(), builder.build())
    }

    CallResult send(FrozenCall call) {
        client.send(call, SendOptions.builder()
            .window(ControlledWindow.starting(ClientWindow.WAIT, { 0L } as LongSupplier)).build())
    }

    static FrozenCall frozenCall(Preparation preparation) {
        preparation instanceof Preparation.Prepared ? preparation.call() : null
    }

    /** The frozen request of a prepared call, or null for a refusal so that assertions through it fail by value. */
    static FrozenRequest frozen(Preparation preparation) {
        preparation instanceof Preparation.Prepared ? preparation.call().request() : null
    }

    /** The frozen body of a prepared call, or an empty map for a refusal so that a missing freeze fails by assertion. */
    static Map body(Preparation preparation) {
        preparation instanceof Preparation.Prepared
            ? new JsonSlurper().parse(preparation.call().request().body().toArray()) as Map
            : [:]
    }

    static void closeAll(List<CloudResponsesHarness> harnesses) {
        Throwable failure = null
        for (harness in harnesses.reverse()) {
            try {
                harness.close()
            } catch (Throwable closing) {
                if (failure == null) {
                    failure = closing
                } else {
                    failure.addSuppressed(closing)
                }
            }
        }
        if (failure != null) {
            throw failure
        }
    }

    @Override
    void close() {
        try {
            client.shutdown()
            assert client.awaitTermination(ClientWindow.WAIT) == org.libprunus.ai.client.CloseOutcome.TERMINATED
        } catch (Throwable failure) {
            try {
                peer.close()
            } catch (Throwable closing) {
                failure.addSuppressed(closing)
            }
            throw failure
        }
        peer.close()
    }
}
