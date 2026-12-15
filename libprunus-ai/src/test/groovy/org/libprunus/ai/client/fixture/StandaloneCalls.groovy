package org.libprunus.ai.client.fixture

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.registeredEndpoint
import static org.libprunus.ai.request.fixture.RequestTestData.*

import java.nio.charset.StandardCharsets
import java.util.function.Consumer
import java.util.function.Function
import java.util.function.ObjIntConsumer
import java.util.function.Predicate
import org.libprunus.ai.cache.CacheBlockBytes
import org.libprunus.ai.cache.ScopedRouteKey
import org.libprunus.ai.catalog.*
import org.libprunus.ai.client.CallResult
import org.libprunus.ai.client.ModelClient
import org.libprunus.ai.client.SendOptions
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.*
import org.libprunus.ai.outcome.*
import org.libprunus.ai.outcome.fixture.OutcomeFacts
import org.libprunus.ai.protocol.*
import org.libprunus.ai.protocol.fixture.FixtureProjection
import org.libprunus.ai.request.*
import org.libprunus.ai.routing.CachePartition
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.search.SearchMode
import org.libprunus.ai.wire.*
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonNumber

final class StandaloneCalls implements AutoCloseable {
    static final int MAXIMUM = 8192
    static final String ANSWER = '"kite"'
    static final String COUNT_PATH = '/count'
    static final String COUNT = '7'
    private static final CredentialSourceId CREDENTIAL_SOURCE = new CredentialSourceId('fixture-source')
    final ModelPeer peer
    final OperationRoute operationRoute

    StandaloneCalls(Delivery delivery = Delivery.SINGLE, ModelPeer peer = null) {
        this.peer = peer ?: answeringPeer(delivery)
        operationRoute = new OperationRoute(Operation.GENERATE, delivery, SINGLE.processing())
        artifact = new AdapterIdentity(new AdapterName('fixture-protocol'), clientVersion())
        identity = org.libprunus.ai.catalog.fixture.CatalogTestData.identity('kite', 'original')
        secondIdentity = org.libprunus.ai.catalog.fixture.CatalogTestData.identity('owl', 'original')
        secondEndpoint = new EndpointId('owl-endpoint')
        instruction = new VersionedText(new InstructionVersion('kite/answer/1'), 'Écrire «a».')
        protocol = new ProtocolId('kite-protocol')
    }

    static ModelPeer answeringPeer(Delivery delivery) {
        ModelPeer.onLoopback(answers(delivery))
    }

    static ModelPeer answeringTlsPeer(Delivery delivery, InetAddress certificateAddress) {
        ModelPeer.onLoopbackWithTls(certificateAddress, answers(delivery))
    }

    private static Function<PeerRequest, PeerReply> answers(Delivery delivery) {
        PeerReply reply = delivery == Delivery.STREAM
            ? PeerReply.events('data: ' + ANSWER + '\n\n')
            : PeerReply.json(ANSWER)
        Function<PeerRequest, PeerReply> responder = { PeerRequest request ->
            request.path() == COUNT_PATH ? PeerReply.json(COUNT) : reply
        } as Function<PeerRequest, PeerReply>
        responder
    }

    final List<ProtocolRegistration> registrations = []
    final List<ModelClient> clients = []
    final ModelIdentity identity
    final ModelIdentity secondIdentity
    final EndpointId secondEndpoint
    final VersionedText instruction
    final ClientWindow time = new ClientWindow()
    final AdapterIdentity artifact
    final ProtocolId protocol

    private static AdapterVersion clientVersion() {
        def properties = new Properties()
        ModelClient.getResourceAsStream('artifact.properties').withCloseable { properties.load(it) }
        new AdapterVersion(properties.getProperty('version'))
    }

    ModelClient.Builder builder(Map overrides = [:]) {
        def inputLimit = resourceLimit(kind: ResourceKind.INPUT, unit: ResourceUnit.BYTES,
            maximum: (long) MAXIMUM, scope: new CapabilityScope(operationRoute, Optional.empty()))
        def processing = processingBuilder(operationRoute, 1).resources(ResourceConstraints.builder().limits(overrides.getOrDefault('limits', [inputLimit]))
            .physical(overrides.getOrDefault('physical', [])).build()).build()
        def route = constraints(operationRoute, processing, 1)
        def transport = new TransportLimits(overrides.getOrDefault('maximum', MAXIMUM), route.transport().reception())
        def facts = RouteConstraints.builder().retention(route.retention()).cache(route.cache()).transport(transport).build()
        def modelBuilder = registrationBuilder(identity, 1, Set.of(operationRoute.delivery())).processing([processing])
            .toolsAndOutput(overrides.get('toolsAndOutput') ?: toolOutputBuilder().tools(Set.of(ToolCount.NONE, ToolCount.SINGLE))
                .strictness(Set.of(Strictness.STRICT)).build()).routes([(operationRoute): facts])
        if (overrides.containsKey('search')) {
            modelBuilder.search(overrides.search)
        }
        def registration = modelBuilder.build()
        def adapter = new LocalProtocol(continuations: overrides.getOrDefault('continuations', false), registrations: registrations, route: operationRoute, identity: artifact, published: overrides.getOrDefault('artifact', artifact), protocol: protocol,
            decodingEvidence: overrides.get('decodingEvidence'), encoding: overrides.get('encoding'),
            counting: overrides.getOrDefault('counting', false))
        def credentialFields = overrides.credentials == null ? [:]
            : [credentialSource: CREDENTIAL_SOURCE]
        def endpoint = registeredEndpoint([origin: peer.origin()] + credentialFields)
        def builder = ModelClient.builder(overrides.getOrDefault('bounds', org.libprunus.ai.construction.ConstructionBounds.PROFILE))
        if (overrides.before != null) {
            (overrides.before as Closure).call(builder)
        }
        builder.endpoint(endpoint).model(registration)
            .protocol(adapter)
            .instructions(InstructionBindings.of([instruction]))
            .maximumConcurrentExchanges(1)
        if (overrides.credentials != null) {
            builder.credentialSource(CREDENTIAL_SOURCE, overrides.credentials)
        }
        if (overrides.secondPeer) {
            def secondRegistration = registrationBuilder(secondIdentity, 1, Set.of(operationRoute.delivery()))
                .endpoint(secondEndpoint).processing([processing]).toolsAndOutput(registration.toolsAndOutput())
                .routes([(operationRoute): facts]).build()
            builder.endpoint(registeredEndpoint([origin: overrides.secondPeer.origin(), destination: destination('owl-account', secondEndpoint),
                sendDomain: new SendDomain('owl-send'), quotaDomain: new QuotaDomain('owl-quota'), cacheDomain: new CacheDomain('owl-cache')] + credentialFields))
                .model(secondRegistration)
        }
        if (overrides.pinnedIdentity) {
            builder.pinnedModel(registrationBuilder(overrides.pinnedIdentity, 1, Set.of(operationRoute.delivery()))
                .processing([processing]).toolsAndOutput(registration.toolsAndOutput()).routes([(operationRoute): facts]).build())
        }
        if (overrides.containsKey('frozenRequestBytes')) {
            builder.frozenRequestBytes(overrides.frozenRequestBytes)
        }
        if (overrides.containsKey('batchAttempts')) {
            builder.batchAttempts(overrides.batchAttempts)
        }
        if (overrides.containsKey('batchReads')) {
            builder.batchReads(overrides.batchReads)
        }
        if (overrides.digest) {
            builder.scopedDigest(endpoint.cacheDomain(), overrides.digest)
        }
        builder
    }

    ModelClient client(Map overrides = [:]) {
        open(builder(overrides))
    }

    ModelClient open(ModelClient.Builder builder) {
        def value = builder.build()
        clients << value
        value
    }

    CallResult submit(ModelClient client, CallRequest request) {
        client.send(client.prepare(request).call(), SendOptions.builder().window(time.original()).build())
    }

    CallRequest request(Map overrides = [:]) {
        def selection = RouteSelection.builder().model(overrides.getOrDefault('model', identity)).processing(SINGLE.processing())
            .delivery(overrides.getOrDefault('delivery', operationRoute.delivery())).build()
        def generation = generationBuilder([
            instruction: overrides.getOrDefault('instruction', instruction),
            tools: overrides.getOrDefault('tools', new ToolOffer.AnswerOnly()),
            history: overrides.getOrDefault('history', CommittedHistory.empty())
        ] + overrides.getOrDefault('generation', [:])).build()
        def cache = overrides.getOrDefault('cache', CacheIntent.REUSE)
        def builder = CallRequest.builder().route(selection).input(generation).cache(cache)
        def partition = overrides.getOrDefault('partition', cache == CacheIntent.REUSE ? 'fixture-partition' : null)
        if (partition != null) {
            builder.partition(CachePartition.of(utf8(partition)))
        }
        if (overrides.notAfter != null) {
            builder.notAfter(overrides.notAfter)
        }
        builder.build()
    }

    @Override
    void close() {
        try {
            List<Throwable> failures = []
            clients.each { client ->
                try {
                    client.shutdown()
                } catch (Throwable failure) {
                    failures.add(failure)
                }
            }
            def unterminated = clients.findAll { client ->
                try {
                    client.awaitTermination(ClientWindow.WAIT) != org.libprunus.ai.client.CloseOutcome.TERMINATED
                } catch (Throwable failure) {
                    failures.add(failure)
                    false
                }
            }
            assert unterminated.empty: "Clients did not terminate: ${unterminated}"
            if (!failures.empty) {
                def failure = failures.first()
                failures.drop(1).each { later ->
                    if (!later.is(failure)) {
                        failure.addSuppressed(later)
                    }
                }
                throw failure
            }
        } finally {
            peer.close()
        }
    }

    private static final class LocalProtocol implements PublishedProtocolProvider {
        boolean continuations
        List<ProtocolRegistration> registrations
        OperationRoute route
        AdapterIdentity published

        AdapterIdentity artifact() { published }
        AdapterIdentity identity
        ProtocolId protocol
        SingleCallProjection.OriginalEvidenceReader decodingEvidence
        Closure encoding
        boolean counting

        List<ProtocolId> protocols() { [protocol] }

        ProtocolPlan compile(ProtocolRegistration registration) {
            registrations.add(registration)
            def facts = registration.model().routes().get(route)
            def search = registration.model().search()
            def support = RouteSupport.builder().cache(facts.cache())
                .encodableSearchModes(Set.of(SearchMode.NETWORK))
                .forcedSearchModes(search.canForceSearch() ? search.domains().keySet() : Set.of()).build()
            def projection = counting ? new CountingProjection() :
                (decodingEvidence == null ? new InstructionProjection() : new DecodingProjection(decodingEvidence))
            projection.encoding = encoding
            ProtocolPlan.builder(registration, identity).batchOperations(Set.of()).toolNameLimit(64)
                .routeSupport(route, support).projection(route, projection)
                .decoder(route, { exchange -> new ReplyDecoder(exchange: exchange.exchange(), continuations: continuations) } as ProtocolDecoderFactory).build()
        }
    }

    private static class InstructionProjection implements SingleCallProjection {
        Closure encoding

        BlockEncoding projectBinding(NamedValue value, int maximumBytes) { BlockEncoding.from(CacheBlockBytes.writeBinding(value, Math.min(maximumBytes, MAXIMUM))) }

        CacheBlockBytes.ToolBlock projectTool(String name, FunctionTool tool) {
            new FixtureProjection(Set.of()).projectTool(name, tool)
        }

        SingleCallProjection.Encoding encode(SingleCallProjection.Input input, SingleCallProjection.Budget budget) {
            if (encoding != null) return encoding(input, budget)
            def blocks = input.generation().orElseThrow().blocks()
            if (blocks.size() != 1 || !(blocks.first() instanceof ProtocolPlan.ProjectedBlock.Text)) {
                return new SingleCallProjection.Encoding.Unsupported()
            }
            String scalar = StandardCharsets.UTF_8.decode(blocks.first().bytes().asReadOnlyBuffer()).toString()
            def tools = input.tools().collect { tool ->
                def bytes = CacheBlockBytes.tool(projectTool(tool.wireName(), tool.definition()), MAXIMUM)
                StandardCharsets.UTF_8.decode(bytes.asReadOnlyBuffer()).toString()
            }
            String fields = tools.empty ? '' : ',"tools":[' + tools.join(',') + ']'
            if (!input.history().empty) {
                def history = input.history().collect { StandardCharsets.UTF_8.decode(it.asReadOnlyBuffer()).toString() }
                fields += ',"history":[' + history.join(',') + ']'
            }
            if (budget.routeKey().present) {
                def block = ScopedRouteKey.Block.projected(utf8('instruction'), blocks.first().bytes())
                def key = budget.routeKey().get().optimizationKey(utf8(''), [block])
                fields += ',"key":"' + key + '"'
            }
            def body = utf8('{"prompt":' + scalar + fields + '}')
            if (body.size() > budget.maximumBytes()) {
                return new SingleCallProjection.Encoding.TooLarge()
            }
            def wire = FrozenRequest.builder(ConstructionBounds.PROFILE)
                .method(HttpMethod.POST).path('/generate').headers([]).body(body).build()
            return { -> wire } as SingleCallProjection.Encoding.Encoded
        }
    }

    private static final class CountingProjection extends InstructionProjection implements InputTokenCounting {
        @Override
        SingleCallProjection.Encoding projectCount(SingleCallProjection.Encoding.Encoded generation) {
            def original = generation.request()
            def count = FrozenRequest.builder(ConstructionBounds.PROFILE).method(original.method()).path(COUNT_PATH)
                .headers(original.headers()).body(original.body()).build()
            return { -> count } as SingleCallProjection.Encoding.Encoded
        }

        @Override
        InputTokenCounting.Reader openCountReader(ReceptionLimits limits) {
            new CountReader()
        }
    }

    private static final class CountReader implements InputTokenCounting.Reader {
        private int status
        private Bytes record

        @Override
        ReceiveBoundary.RecordDisposition head(TransportExchange.ResponseHead head) {
            status = head.status()
            ReceiveBoundary.RecordDisposition.ACCEPT
        }

        @Override
        ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord received) {
            record = received.data()
            ReceiveBoundary.RecordDisposition.ACCEPT
        }

        @Override
        InputTokenCounting.Decoded finish(TransportSubmission.OriginalAttempt original, TransportExchange.Received received) {
            def count = status == 200 && record == utf8(COUNT)
                ? new InputTokenCountOutcome.Counted(new JsonNumber(COUNT))
                : new InputTokenCountOutcome.Uncertain()
            new InputTokenCounting.Decoded(count, Optional.empty(), Set.of())
        }
    }

    private static final class DecodingProjection extends InstructionProjection implements SingleCallProjection.OriginalEvidenceReader {
        private final SingleCallProjection.OriginalEvidenceReader reader

        DecodingProjection(SingleCallProjection.OriginalEvidenceReader reader) {
            this.reader = reader
        }

        @Override
        SingleCallProjection.OriginalShape read(ProtocolPlan plan, OperationRoute route, ExchangeId exchange, Bytes encoding) {
            reader.read(plan, route, exchange, encoding)
        }
    }

    private static final class ReplyDecoder implements SingleCallDecoder.Streaming {
        boolean continuations
        ExchangeId exchange
        int status
        Bytes record

        ReceiveBoundary.RecordDisposition head(TransportExchange.ResponseHead head) {
            status = head.status()
            ReceiveBoundary.RecordDisposition.ACCEPT
        }

        Optional<Consumer<String>> text = Optional.empty()
        Optional<ObjIntConsumer<SearchObservation>> search = Optional.empty()

        void observe(
                Optional<Consumer<String>> text,
                Runnable stopPreview,
                Optional<ObjIntConsumer<SearchObservation>> search) {
            this.text = text
            this.search = search
        }

        OriginalObservations.Partial partial() {
            new OriginalObservations.Partial(exchange ?: new ExchangeId('unbound'), List.of(), Optional.empty())
        }

        void acceptRecord(Bytes data) {
            record = data
            if (data == utf8(ANSWER)) {
                text.ifPresent { it.accept('kite') }
                search.ifPresent { it.accept(OutcomeFacts.searchObservation(), data.size()) }
            }
        }

        SingleCallDecoder.Decoded finish(TransportSubmission.OriginalAttempt original, TransportExchange.Received received,
                SingleCallProjection.Encoding.Encoded encoding, Predicate<ReportedUrl.Value> citationDestination, org.libprunus.ai.outcome.OriginalObservations observations) {
            def processing = new ObservedProcessing.Verified(original.route().processing(), ProcessingEvidenceBasis.TRUSTED_RESPONSE)
            def outcome = original.exchange() == exchange && original.request().is(encoding.request())
                && status == 200 && record == utf8(ANSWER)
                ? observations.answered(exchange, new ExecutedAnswer.Candidate(new Answer.Text('kite')), processing, OutcomeFacts.usage())
                : observations.uncertain()
            def turn = continuations && outcome instanceof CallOutcome.Answered ?
                Optional.of({ results -> results.empty ? Optional.of(record) : Optional.empty() } as SingleCallDecoder.VerifiedTurn) : Optional.empty()
            new SingleCallDecoder.Decoded(exchange, outcome, turn)
        }

    }
}
