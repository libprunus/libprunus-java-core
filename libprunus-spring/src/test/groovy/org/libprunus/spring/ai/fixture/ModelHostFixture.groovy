package org.libprunus.spring.ai.fixture

import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.DESTINATION
import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.DOMAIN
import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.MODEL
import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.ROUTE

import java.nio.charset.StandardCharsets
import java.util.function.Function
import org.libprunus.ai.catalog.ModelRegistration
import org.libprunus.ai.client.CallResult
import org.libprunus.ai.client.ModelClient
import org.libprunus.ai.client.Preparation
import org.libprunus.ai.client.SendOptions
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.PeerGate
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRequest
import org.libprunus.ai.identity.QuotaDomain
import org.libprunus.ai.identity.SendDomain
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.openai.registration.fixture.RerankingFixture
import org.libprunus.ai.outcome.ObservedProcessing
import org.libprunus.ai.outcome.ProcessingEvidenceBasis
import org.libprunus.ai.protocol.VerifiedDirectRoute
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.InstructionBindings
import org.libprunus.ai.request.Reranking
import org.libprunus.ai.request.RouteSelection
import org.libprunus.ai.routing.CacheIsolation
import org.libprunus.ai.routing.EndpointAuthentication
import org.libprunus.ai.routing.EndpointRegistration
import org.libprunus.core.bytes.Bytes

/** A loopback model peer plus the host-side registrations that point at it. */
final class ModelHostFixture implements AutoCloseable {
    static final long BUDGET_MILLIS = ClientWindow.WAIT.toMillis()
    static final String RESPONSE = '{"object":"list","model":"' + MODEL +
        '","results":[{"index":0,"relevance_score":0.8}],"usage":{"prompt_tokens":9}}'

    final PeerGate gate = new PeerGate()
    final ModelPeer peer
    final EndpointRegistration endpoint
    final ModelRegistration model

    enum Reply { ANSWERED, HELD }

    ModelHostFixture(Reply replyKind) {
        def answer = Bytes.copyOf(RESPONSE.getBytes(StandardCharsets.UTF_8))
        PeerReply reply = switch (replyKind) {
            case Reply.ANSWERED -> PeerReply.json(RESPONSE)
            case Reply.HELD -> PeerReply.gated(gate).mediaType('application/json').before([]).after([answer]).build()
        }
        peer = ModelPeer.onLoopback({ PeerRequest request -> reply } as Function<PeerRequest, PeerReply>)
        try {
            endpoint = EndpointRegistration.builder()
                .authentication(EndpointAuthentication.none())
                .destination(DESTINATION)
                .origin(peer.origin())
                .region('local')
                .sendDomain(new SendDomain('send'))
                .quotaDomain(new QuotaDomain('quota'))
                .cacheDomain(DOMAIN)
                .isolation(CacheIsolation.SHARED)
                .connectTimeout(ClientWindow.WAIT)
                .build()
            model = RerankingFixture.model()
        } catch (Throwable failure) {
            peer.close()
            throw failure
        }
    }

    ModelClient.Builder hostBuilder() {
        completed(ModelClient.builder())
    }

    ModelClient.Builder completeBuilder() {
        completed(ModelClient.builder().endpoint(endpoint).model(model).maximumConcurrentExchanges(1))
    }

    private ModelClient.Builder completed(ModelClient.Builder builder) {
        def processing = new ObservedProcessing.Verified(
            ROUTE.processing(), ProcessingEvidenceBasis.VERIFIED_ROUTE_GUARANTEE)
        def pool = new VerifiedDirectRoute.RankPool(
            model, ROUTE, endpoint.origin(), DESTINATION, 'b11556',
            { original -> Optional.of(new VerifiedDirectRoute.ProcessingFact(original, DESTINATION, processing)) })
        builder.protocol(OpenAi.protocols())
            .directRoutes({ identity, route -> Optional.of(pool) } as VerifiedDirectRoute.Deployment)
            .instructions(InstructionBindings.of([]))
    }

    Preparation prepare(ModelClient client, String query) {
        client.prepare(CallRequest.builder()
            .route(RouteSelection.builder()
                .model(model.identity())
                .delivery(ROUTE.delivery())
                .processing(ROUTE.processing())
                .build())
            .cache(CacheIntent.DISABLED)
            .input(new Reranking(query, ['first'], 1))
            .build())
    }

    CallResult send(ModelClient client, String query) {
        def prepared = (Preparation.Prepared) prepare(client, query)
        client.send(prepared.call(), SendOptions.builder().window(new ClientWindow().original()).build())
    }

    @Override
    void close() {
        peer.close()
    }
}
