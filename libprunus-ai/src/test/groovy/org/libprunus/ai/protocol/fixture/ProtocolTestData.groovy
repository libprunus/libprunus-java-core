package org.libprunus.ai.protocol.fixture

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*

import java.time.Duration
import java.util.function.Function
import org.libprunus.ai.catalog.*
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProtocolId
import org.libprunus.ai.protocol.*
import org.libprunus.ai.routing.EndpointRegistration
import org.libprunus.ai.routing.fixture.RoutingTestData
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.ai.wire.JsonRecordReader
import org.libprunus.core.bytes.Bytes

final class ProtocolTestData {
    static final ProtocolId PROTOCOL = new ProtocolId('kite-protocol')
    static final AdapterIdentity ADAPTER = new AdapterIdentity(new AdapterName('fixture-adapter'), new AdapterVersion('fixture-6.2'))

    static EndpointRegistration registeredEndpoint(Map overrides = [:]) {
        RoutingTestData.endpoint([destination: destination('kite-account')] + overrides)
    }

    static VerifiedDirectRoute.RankPool pinnedRankPool(
            ModelRegistration model, OperationRoute route, EndpointRegistration endpoint,
            VerifiedDirectRoute.ExchangeEvidence evidence) {
        new VerifiedDirectRoute.RankPool(model, route, endpoint.origin(), endpoint.destination(), 'pinned', evidence)
    }

    static ModelRegistration model(Map fields = [:]) {
        def original = registration(identity('kite', 'original'), 1)
        def profiles = fields.getOrDefault('processing', original.processing())
        def routes = fields.getOrDefault('routes', original.routes())
        def deliveries = fields.getOrDefault('deliveries', original.operations().allowed().get(SINGLE.operation()))
        registrationBuilder(fields.getOrDefault('identity', original.identity()), 1, deliveries)
            .operations(fields.getOrDefault('operations', new OperationCapabilities([(Operation.GENERATE): deliveries])))
            .protocol(fields.getOrDefault('protocol', PROTOCOL))
            .remoteModel(fields.getOrDefault('remoteModel', original.remoteModel()))
            .displayName(fields.getOrDefault('displayName', original.displayName()))
            .namingRule(fields.getOrDefault('namingRule', NAMING_RULE))
            .search(fields.getOrDefault('search', original.search()))
            .reasoning(fields.getOrDefault('reasoning', original.reasoning()))
            .toolsAndOutput(fields.getOrDefault('toolsAndOutput', original.toolsAndOutput()))
            .processing(profiles).routes(routes).build()
    }

    static ModelRegistration modelWithErasure(Set<VerifiedErasure> proofs) {
        def original = model()
        def single = original.routes().get(SINGLE)
        def retention = retentionPolicyBuilder([(RetentionMechanism.PROMPT_CACHE):
            retentionBuilder(Duration.ZERO, Duration.ofMinutes(1), proofs).build()]).build()
        def changed = RouteConstraints.builder().retention(retention).transport(single.transport()).cache(single.cache()).build()
        model(routes: original.routes() + [(SINGLE): changed])
    }

    static ProtocolRegistration registered(Map fields = [:]) {
        assembleRegistration(fields.getOrDefault('model', model()),
            fields.getOrDefault('endpoint', registeredEndpoint()))
    }

    static ProtocolRegistration assembleRegistration(ModelRegistration model, EndpointRegistration endpoint) {
        ProtocolRegistration.builder().model(model).endpoint(endpoint).build()
    }

    static SearchCapabilities searchCapabilities(Set<SearchMode> modes, boolean canForceSearch) {
        SearchCapabilities.builder()
            .domains(modes.collectEntries { mode -> [(mode): new SearchDomains.All()] })
            .canForceSearch(canForceSearch).build()
    }

    static RouteSupport.Builder routeSupportBuilder(Map fields = [:]) {
        RouteSupport.builder()
            .encodableSearchModes(fields.getOrDefault('encodableSearchModes', Set.of(SearchMode.NETWORK)))
            .forcedSearchModes(fields.getOrDefault('forcedSearchModes', Set.of()))
            .cache(fields.getOrDefault('cache', new RouteCacheRestrictions(Set.of(CacheUse.REUSE),
                Set.of(cacheProfile(false, 'single-cache')))))
    }

    static ProtocolPlan plan(ProtocolRegistration registration, Map fields = [:]) {
        def routes = registration.model().routes()
        def batchRoutes = routes.keySet().findAll { it.delivery() == Delivery.BATCH }
        def operations = fields.getOrDefault('batchOperations', batchRoutes ? BatchTestProtocol.FILE_WRITES : Set.of())
        def builder = ProtocolPlan.builder(registration, ADAPTER)
            .toolNameLimit(fields.getOrDefault('nameLimit', 64))
            .batchOperations(operations)
        def decoders = fields.getOrDefault('decoders', [:])
        def support = fields.getOrDefault('routeSupports', [:])
        routes.each { route, facts ->
            builder.projection(route, new FixtureProjection(Set.of()))
                .decoder(route, decoders.getOrDefault(route, new ReadingFactory()))
            if (route != fields.get('omitSupport')) {
                builder.routeSupport(route, routeSupportBuilder([cache: facts.cache()] + support.getOrDefault(route, [:])).build())
            }
        }
        if (operations == BatchTestProtocol.FILE_WRITES) {
            batchRoutes.each { builder.batchProtocol(it, new BatchTestProtocol()) }
        }
        builder.build()
    }

    static RecordingProvider provider(List<ProtocolId> protocols = [PROTOCOL],
                                      Function<ProtocolRegistration, ProtocolPlan> compiler = { plan(it) }) {
        new RecordingProvider(protocols, compiler)
    }

    static final class RecordingProvider implements ProtocolProvider {
        private final List<ProtocolId> supported
        private final Function<ProtocolRegistration, ProtocolPlan> compiler
        final List<ProtocolRegistration> compiled = []

        RecordingProvider(List<ProtocolId> supported, Function<ProtocolRegistration, ProtocolPlan> compiler) {
            this.supported = supported
            this.compiler = compiler
        }

        @Override
        List<ProtocolId> protocols() {
            supported
        }

        @Override
        ProtocolPlan compile(ProtocolRegistration registration) {
            compiled.add(registration)
            compiler.apply(registration)
        }
    }

    static final class ReadingFactory implements ProtocolDecoderFactory {
        final List<ReadingDecoder> opened = []

        @Override
        ProtocolDecoder open(DecodingExchange exchange) {
            def decoder = new ReadingDecoder(exchange)
            opened.add(decoder)
            decoder
        }
    }

    static final class ReadingDecoder implements ProtocolDecoder {
        final DecodingExchange exchange
        final List<String> accepted = []
        final List<JsonRecordReader.Problem> rejected = []
        private final JsonRecordReader reader

        ReadingDecoder(DecodingExchange exchange) {
            this.exchange = exchange
            reader = JsonRecordReader.open(exchange.reception())
        }

        @Override
        void acceptRecord(Bytes record) {
            def result = reader.read(record) { cursor ->
                cursor.next()
                cursor.text()
            }
            if (result instanceof JsonRecordReader.Result.Accepted) {
                accepted.add(result.value())
            } else {
                rejected.add(result.problem())
            }
        }
    }
}
