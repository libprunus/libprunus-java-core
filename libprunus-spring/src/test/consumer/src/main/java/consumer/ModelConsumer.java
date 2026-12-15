package consumer;

import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.DESTINATION;
import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.DOMAIN;
import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.LIMIT;
import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.MODEL;
import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.ROUTE;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.client.ModelClient;
import org.libprunus.ai.client.Preparation;
import org.libprunus.ai.client.SendOptions;
import org.libprunus.ai.client.fixture.ClientWindow;
import org.libprunus.ai.client.fixture.ModelPeer;
import org.libprunus.ai.client.fixture.PeerReply;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.QuotaDomain;
import org.libprunus.ai.identity.SendDomain;
import org.libprunus.ai.openai.registration.OpenAi;
import org.libprunus.ai.openai.registration.fixture.RerankingFixture;
import org.libprunus.ai.openai.responses.fixture.ResponsesRegistration;
import org.libprunus.ai.outcome.Answer;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.outcome.ObservedProcessing;
import org.libprunus.ai.outcome.ProcessingEvidenceBasis;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.protocol.ProtocolProvider;
import org.libprunus.ai.protocol.VerifiedDirectRoute;
import org.libprunus.ai.request.CacheIntent;
import org.libprunus.ai.request.CallRequest;
import org.libprunus.ai.request.InstructionBindings;
import org.libprunus.ai.request.NamedValue;
import org.libprunus.ai.request.Reranking;
import org.libprunus.ai.request.RouteSelection;
import org.libprunus.ai.routing.CacheIsolation;
import org.libprunus.ai.routing.EndpointAuthentication;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonString;
import org.libprunus.spring.ai.ModelAiAutoConfiguration;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

public final class ModelConsumer {
    private enum Scenario {
        SEND,
        WITHOUT_TRANSPORT,
        DUPLICATE_PROTOCOL
    }

    private ModelConsumer() {}

    public static void main(String[] arguments) throws Exception {
        var scenario = Scenario.valueOf(arguments[0]);
        String body = """
                {"object":"list","model":"%s","results":[{"index":0,"relevance_score":0.8}],"usage":{"prompt_tokens":9}}
                """.formatted(MODEL);
        try (var peer = ModelPeer.onLoopback(request -> PeerReply.json(body))) {
            var model = RerankingFixture.model();
            var endpoint = EndpointRegistration.builder()
                    .authentication(EndpointAuthentication.none())
                    .destination(DESTINATION)
                    .origin(peer.origin())
                    .region("local")
                    .sendDomain(new SendDomain("send"))
                    .quotaDomain(new QuotaDomain("quota"))
                    .cacheDomain(DOMAIN)
                    .isolation(CacheIsolation.SHARED)
                    .connectTimeout(ClientWindow.WAIT)
                    .build();
            var processing = new ObservedProcessing.Verified(
                    ROUTE.processing(), ProcessingEvidenceBasis.VERIFIED_ROUTE_GUARANTEE);
            var pool = new VerifiedDirectRoute.RankPool(
                    model,
                    ROUTE,
                    peer.origin(),
                    DESTINATION,
                    "b11556",
                    original -> Optional.of(new VerifiedDirectRoute.ProcessingFact(original, DESTINATION, processing)));
            var protocols = OpenAi.protocols();
            var builder = ModelClient.builder()
                    .endpoint(endpoint)
                    .model(model)
                    .protocol(protocols)
                    .directRoutes((identity, route) -> Optional.of(pool))
                    .instructions(InstructionBindings.of(List.of()))
                    .maximumConcurrentExchanges(1);

            switch (scenario) {
                case DUPLICATE_PROTOCOL -> {
                    try {
                        builder.protocol(protocols);
                        throw new AssertionError("Duplicate registration succeeded");
                    } catch (IllegalArgumentException expected) {
                        assert "Protocol registration is invalid".equals(expected.getMessage());
                    }
                    assert peer.requests().isEmpty();
                }
                case SEND, WITHOUT_TRANSPORT -> {
                    ModelClient client;
                    try (var context = new AnnotationConfigApplicationContext()) {
                        context.getEnvironment()
                                .getPropertySources()
                                .addFirst(new MapPropertySource("model", Map.of("libprunus.ai.enabled", "true")));
                        context.registerBean(ModelClient.Builder.class, () -> builder);
                        context.register(ModelAiAutoConfiguration.class);
                        try {
                            context.refresh();
                        } catch (BeanCreationException failure) {
                            if (scenario != Scenario.WITHOUT_TRANSPORT) throw failure;
                            assert "Transport provider is missing"
                                    .equals(failure.getMostSpecificCause().getMessage());
                            assert peer.requests().isEmpty();
                            return;
                        }
                        assert scenario == Scenario.SEND;
                        verifyResponsesProjection(protocols);
                        client = context.getBean(ModelClient.class);
                        var request = CallRequest.builder()
                                .route(RouteSelection.builder()
                                        .model(model.identity())
                                        .delivery(ROUTE.delivery())
                                        .processing(ROUTE.processing())
                                        .build())
                                .cache(CacheIntent.DISABLED)
                                .input(new Reranking("query", List.of("first"), 1))
                                .build();
                        var prepared = (Preparation.Prepared) client.prepare(request);
                        var result = client.send(
                                prepared.call(),
                                SendOptions.builder()
                                        .window(new ClientWindow().original())
                                        .build());
                        var answered = (CallOutcome.Answered) result.outcome();
                        var ranking = (Answer.Ranking) ((ExecutedAnswer.Candidate) answered.answer()).value();
                        assert ranking.documents().size() == 1
                                && ranking.documents().getFirst().index() == 0;
                        assert peer.requests().size() == 1
                                && "/v1/rerank"
                                        .equals(peer.requests().getFirst().path());
                    }
                    assert client.isTerminated();
                }
            }
        }
    }

    private static void verifyResponsesProjection(ProtocolProvider protocols) {
        var route = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId("selected"));
        var reception = ReceptionLimits.builder().recordBytes(LIMIT).records(1).build();
        var registration = new ResponsesRegistration().build(route, "catalog-model", DESTINATION, reception);
        var projection = protocols.compile(registration).projection(route);
        var binding = new NamedValue("note", new JsonString("visible"));
        byte[] expected = "{\"name\":\"note\",\"value\":\"visible\"}".getBytes(StandardCharsets.UTF_8);
        var encoded = (BlockEncoding.Written) projection.projectBinding(binding, expected.length);
        assert encoded.bytes().equals(Bytes.copyOf(expected));
        assert projection.projectBinding(binding, expected.length - 1) == BlockEncoding.Problem.TOO_LARGE;
    }
}
