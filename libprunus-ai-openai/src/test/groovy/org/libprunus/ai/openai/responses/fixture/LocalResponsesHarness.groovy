package org.libprunus.ai.openai.responses.fixture

import java.util.function.LongSupplier
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.client.CallResult
import org.libprunus.ai.client.ModelClient
import org.libprunus.ai.client.Preparation
import org.libprunus.ai.client.SendOptions
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.PeerScript
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.identity.ProtocolId
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.InstructionBindings
import org.libprunus.ai.request.RouteSelection
import org.libprunus.ai.routing.CachePartition

final class LocalResponsesHarness implements AutoCloseable {
    static final ProtocolId PROTOCOL = new ProtocolId('llama-cpp-responses')

    final PeerScript script = new PeerScript()
    final ModelPeer peer = ModelPeer.onLoopback(script)
    final OperationRoute route = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('selected'))
    private ModelClient client

    LocalResponsesHarness() {
        try {
            def registration = ResponsesFixtures.registrationFor(route, [origin: peer.origin().toString(), protocol: PROTOCOL])
            def endpoint = new ResponsesRegistration(origin: peer.origin()).endpoint(ResponsesFixtures.DESTINATION)
            client = ModelClient.builder()
                .endpoint(endpoint).model(registration.model()).protocol(OpenAi.protocols())
                .instructions(InstructionBindings.of([ResponsesFixtures.INSTRUCTION]))
                .maximumConcurrentExchanges(1).build()
        } catch (Throwable failure) {
            peer.close()
            throw failure
        }
    }

    ModelClient client() { client }

    Preparation.Prepared prepared() {
        def selection = RouteSelection.builder().model(CloudResponsesHarness.IDENTITY).processing(route.processing())
            .delivery(route.delivery()).build()
        def request = CallRequest.builder().route(selection).input(ResponsesFixtures.generation()).cache(CacheIntent.REUSE)
            .partition(CachePartition.of(ResponsesFixtures.bytes('fixture-partition'))).build()
        def preparation = client.prepare(request)
        assert preparation instanceof Preparation.Prepared: "The registered llama-cpp-responses route must freeze but was ${preparation}"
        (Preparation.Prepared) preparation
    }

    CallResult send(Preparation.Prepared preparation) {
        client.send(preparation.call(), SendOptions.builder()
            .window(ControlledWindow.starting(ClientWindow.WAIT, { 0L } as LongSupplier)).build())
    }

    @Override
    void close() {
        try {
            client.shutdown()
            assert client.awaitTermination(ClientWindow.WAIT) == org.libprunus.ai.client.CloseOutcome.TERMINATED
        } finally {
            peer.close()
        }
    }
}
