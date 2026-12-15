package org.libprunus.ai.client

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.registeredEndpoint
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.cache.CacheBlockBytes
import org.libprunus.ai.catalog.*
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.*
import org.libprunus.ai.protocol.*
import org.libprunus.ai.request.*
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.ai.wire.HttpMethod
import spock.lang.Specification

class RerankingPreparationIntegrationSpec extends Specification {
    private static final OperationRoute ROUTE = new OperationRoute(Operation.RERANK, Delivery.SINGLE, SINGLE.processing())
    private static final ResourceLimit INPUT = new ResourceLimit(ResourceKind.INPUT, 5, ResourceUnit.BYTES,
        new CapabilityScope(ROUTE, Optional.empty()))
    private static final ExchangeId EXCHANGE = new ExchangeId('ranking-original')
    private static final int ITEMS = 2
    private enum Bindings { ORIGINAL, TOOLS, HISTORY }

    def 'reranking preparation freezes a request only while the documents fit the client item bound'() {
        given:
        def projection = new RankProjection()
        def client = client(projection)
        def ranking = request(query, documents)
        def originalBytes = utf8('Original ranking')

        when:
        def prepared = client.prepare(ranking)

        then:
        verifyAll {
            if (problem == null) {
                assert prepared.call().request().body() == originalBytes
                assert prepared.call().decoding().shape() == new EffectiveShape.Reranking(documents.size(), 1)
                assert projection.writes == [ranking.input()]
            } else {
                assert prepared == new Preparation.Refused(problem)
                assert projection.writes.empty
            }
        }

        cleanup:
        stop(client)

        where:
        query | documents       || problem
        '北'  | ['a', 'b']      || null
        'q'   | ['a', 'b', 'c'] || PreparationProblem.CALL_INVALID
    }

    def 'ranking decoding restores only the authenticated original result width and carries no tool history'() {
        given:
        def projection = new RankProjection()
        def client = client(projection)
        def selected = request('q', ['x', 'y']).route()
        def evidence = new OriginalDecodingEvidence(EXCHANGE, new ProtocolDecodingEvidence(utf8('rank ledger')))
        def digest = org.libprunus.core.bytes.Bytes.copyOf(new byte[32])
        def tools = binding == Bindings.TOOLS ? [lookup: new ToolReference('lookup', digest)] : [:]
        def history = binding == Bindings.HISTORY ? [new HistoryReference(digest)] : []
        def supplied = new DecodingRestoreRequest(selected, new EffectiveShape.Reranking(count, limit),
            new DecodingBindings(tools, history), evidence)

        when:
        def restored = client.restoreDecoding(supplied)

        then:
        verifyAll {
            if (matches) {
                assert restored instanceof DecodingRestoration.Restored
                assert restored.decoding().route() == ROUTE
                assert restored.decoding().shape() == new EffectiveShape.Reranking(2, 1)
                assert restored.decoding().tools().isEmpty()
                assert restored.decoding().history().empty
            } else {
                assert restored == new DecodingRestoration.Refused(PreparationProblem.CALL_INVALID)
            }
            projection.reads == (binding == Bindings.ORIGINAL ? [[ROUTE, EXCHANGE, evidence.protocol().encoding()]] : [])
            projection.writes.empty
        }

        cleanup:
        stop(client)

        where:
        count | limit | binding           || matches
        2     | 1     | Bindings.ORIGINAL || true
        2     | 2     | Bindings.ORIGINAL || false
        1     | 1     | Bindings.ORIGINAL || false
        2     | 1     | Bindings.TOOLS    || false
        2     | 1     | Bindings.HISTORY  || false
    }

    private static CallRequest request(String query, List<String> documents) {
        def selection = RouteSelection.builder().model(identity('kite', 'rank')).delivery(ROUTE.delivery())
            .processing(ROUTE.processing()).build()
        CallRequest.builder().route(selection).input(new Reranking(query, documents, 1))
            .cache(CacheIntent.DISABLED).build()
    }

    private static ModelClient client(RankProjection projection) {
        def processing = processingBuilder(ROUTE, 1).cache(cacheProfile(true, 'single-cache'))
            .resources(ResourceConstraints.builder().limits([INPUT]).physical([]).build()).build()
        def constraints = constraints(ROUTE, processing, 1)
        def model = registrationBuilder(identity('kite', 'rank'), 1, Set.of(Delivery.SINGLE))
            .operations(new OperationCapabilities([(Operation.RERANK): Set.of(Delivery.SINGLE)]))
            .search(SearchCapabilities.builder().domains([:]).build()).processing([processing]).routes([(ROUTE): constraints]).build()
        def provider = [
            protocols: { [model.protocol()] },
            artifact: { ClientArtifacts.TRANSPORT },
            compile: { ProtocolRegistration registration ->
                ProtocolPlan.builder(registration, ClientArtifacts.TRANSPORT).batchOperations(Set.of()).toolNameLimit(64)
                    .routeSupport(ROUTE, RouteSupport.builder().encodableSearchModes(Set.of())
                        .forcedSearchModes(Set.of()).cache(constraints.cache()).build())
                    .projection(ROUTE, projection)
                    .decoder(ROUTE, { ignored -> throw new AssertionError('No request is sent') } as ProtocolDecoderFactory).build()
            }
        ] as PublishedProtocolProvider
        ModelClient.builder(ConstructionBounds.builder().items(ITEMS).build()).endpoint(registeredEndpoint())
            .model(model).protocol(provider).instructions(InstructionBindings.of([])).maximumConcurrentExchanges(1).build()
    }

    private static void stop(ModelClient client) {
        if (client != null) {
            client.shutdown()
            assert client.awaitTermination(ClientWindow.WAIT) == org.libprunus.ai.client.CloseOutcome.TERMINATED: 'Stopping ranking client'
        }
    }

    private static final class RankProjection implements SingleCallProjection, SingleCallProjection.OriginalEvidenceReader {
        final List writes = []
        final List reads = []

        SingleCallProjection.Encoding encode(SingleCallProjection.Input input, SingleCallProjection.Budget budget) {
            writes.add(input.request().input())
            def request = FrozenRequest.builder(ConstructionBounds.PROFILE).method(HttpMethod.POST)
                .path('/rank').headers([]).body(utf8('Original ranking')).build()
            return { -> request } as SingleCallProjection.Encoding.Encoded
        }

        SingleCallProjection.OriginalShape read(ProtocolPlan plan, OperationRoute route, ExchangeId exchange,
                                                org.libprunus.core.bytes.Bytes encoding) {
            reads.add([route, exchange, encoding])
            new SingleCallProjection.OriginalShape.Reranking(2, 1)
        }

        BlockEncoding projectBinding(NamedValue value, int maximumBytes) { throw new AssertionError('Unexpected binding') }
        CacheBlockBytes.ToolBlock projectTool(String name, FunctionTool tool) { throw new AssertionError('Unexpected tool') }
    }
}
