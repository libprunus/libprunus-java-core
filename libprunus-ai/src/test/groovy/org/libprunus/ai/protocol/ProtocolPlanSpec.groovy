package org.libprunus.ai.protocol

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.*
import static org.libprunus.ai.request.fixture.RequestTestData.reranking
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.catalog.CapabilityScope
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.ResourceKind
import org.libprunus.ai.catalog.ResourceUnit
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.protocol.fixture.BatchTestProtocol
import org.libprunus.ai.protocol.fixture.FixtureProjection
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.InstructionVersion
import org.libprunus.ai.request.RouteSelection
import org.libprunus.ai.request.VersionedText
import org.libprunus.ai.routing.fixture.TraversalGuardedInputs
import org.libprunus.ai.search.SearchMode
import org.libprunus.ai.wire.JsonRecordReader
import spock.lang.Specification

class ProtocolPlanSpec extends Specification {
    private static final long DECODER_WORKER_BUDGET_SECONDS = 10L
    private static final long DECODER_RENDEZVOUS_BUDGET_SECONDS = 5L
    private static final ConstructionBounds BOUNDS = ConstructionBounds.PROFILE

    def "member projection refuses a mismatched #binding before returning a projected request"() {
        given:
        def fixture = new BatchTestData()
        def compiled = plan(fixture.registration)
        def original = fixture.member('paper-kite').request()
        def selection = RouteSelection.builder()
            .model(binding == ProjectionBinding.MODEL ? identity('kite', 'other-descriptor') : original.route().model())
            .processing(binding == ProjectionBinding.PROCESSING ? new ProcessingId('other-processing') : BATCH.processing())
            .delivery(binding == ProjectionBinding.DELIVERY ? Delivery.SINGLE : Delivery.BATCH).build()
        def request = CallRequest.builder().route(selection).cache(CacheIntent.DISABLED)
            .input(binding == ProjectionBinding.INPUT ? reranking() : original.input()).build()
        def log = new RefusalLogCapture()

        when:
        compiled.projectRequest(BATCH, request)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Call request must match the projected route'
        fixture.protocol.memberBudgets.empty
        fixture.peer.requests().empty
        log.assertRefusal(RefusalRule.BINDING.label(), 'call request')

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        binding << ProjectionBinding.values()
    }

    def "an instruction exceeding the route byte budget refuses projection before member encoding"() {
        given:
        def fixture = new BatchTestData(model: BatchTestData.modelWithUploadCap(12))
        def compiled = plan(fixture.registration)
        def instruction = new VersionedText(new InstructionVersion('fixture/instruction/projection-limit/1'), 'Describe this blue paper kite.')
        def request = fixture.member('paper-kite', [generation: [instruction: instruction]]).request()
        def log = new RefusalLogCapture()

        when:
        compiled.projectRequest(BATCH, request)

        then:
        thrown(IllegalArgumentException)
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'call projection')
        fixture.protocol.memberBudgets.empty
        fixture.peer.requests().empty

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }
    }

    private enum ProjectionBinding {
        MODEL, PROCESSING, DELIVERY, INPUT
    }

    def "projection lookup refuses a route with no compiled projection"() {
        given:
        def compiled = plan(registered())
        def route = new OperationRoute(Operation.GENERATE, Delivery.STREAM, SINGLE.processing())
        def log = new RefusalLogCapture()

        when:
        compiled.projection(route)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Block projection is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'block projection')

        cleanup:
        log?.close()
    }

    def "the compiled file profile supplies the original member projection and only the registered file writes"() {
        given:
        def fixture = new BatchTestData()
        def original = fixture.registration
        def selected = fixture.protocol
        def factory = new ReadingFactory()
        def provider = provider([PROTOCOL]) { BatchTestProtocol.plan(it, selected,
            Set.of(AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION), BATCH, [(BATCH): factory]) }
        def compiled = ProtocolCompiler.compile([provider], [original], BOUNDS).plans().first()
        def request = fixture.member('member-1').request()

        when:
        def projected = compiled.projectRequest(BATCH, request)
        def first = compiled.openDecoder(new ExchangeId('first-batch-exchange'), BATCH)
        def second = compiled.openDecoder(new ExchangeId('second-batch-exchange'), BATCH)

        then:
        verifyAll {
            projected.original().is(request)
            compiled.registration() == original
            compiled.batchProtocol(BATCH).orElseThrow().is(selected)
            compiled.batchProtocol(SINGLE).isEmpty()
            compiled.batchOperations() == Set.of(AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION)
            !first.is(second)
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "opening a decoder refuses a missing exchange before opening its factory"() {
        given:
        def opened = []
        ProtocolDecoderFactory factory = { exchange ->
            opened << exchange
            new ReadingFactory().open(exchange)
        }
        def compiled = plan(registered(), [decoders: [(SINGLE): factory]])
        def log = new RefusalLogCapture()

        when:
        compiled.openDecoder(null, SINGLE)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Exchange identity is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'exchange identity')
        opened.isEmpty()

        cleanup:
        log?.close()
    }

    def "publishes the provider artifact and immutable original operation and batch selections"() {
        given:
        def supplied = registered()
        def expectedRoutes = supplied.model().routes().keySet()
        def batchOperations = [AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION] as Set
        def expectedBatchOperations = Set.copyOf(batchOperations)
        def selected = provider([PROTOCOL]) { plan(it, [batchOperations: batchOperations]) }

        when:
        def result = ProtocolCompiler.compile([selected], [supplied], BOUNDS).plans().first()
        batchOperations.clear()

        then:
        def actualRoutes = result.model().routes().keySet()
        def actualBatchOperations = result.batchOperations()
        !expectedRoutes.isEmpty()
        !actualRoutes.isEmpty()
        actualRoutes.size() == expectedRoutes.size()
        !expectedBatchOperations.isEmpty()
        !actualBatchOperations.isEmpty()
        actualBatchOperations.size() == expectedBatchOperations.size()

        verifyAll {
            result.adapter().name().text() == 'fixture-adapter'
            result.adapter().version().text() == 'fixture-6.2'
            result.protocol() == PROTOCOL
            result.model().operations().allowed() == [(Operation.GENERATE): Set.of(Delivery.SINGLE, Delivery.BATCH)]
            actualRoutes == expectedRoutes
            result.endpoint().destination() == supplied.endpoint().destination()
            actualBatchOperations == expectedBatchOperations
            result.toolNameLimit() == 64
            result.limits(new CapabilityScope(SINGLE, Optional.empty())) == [
                resourceLimit(kind: ResourceKind.INPUT, maximum: 1_000L, unit: ResourceUnit.TOKENS)
            ]
        }
    }

    def "refuses mutation of the published #view"(String view) {
        given:
        def compiled = ProtocolCompiler.compile([provider()], [registered()], BOUNDS).plans().first()
        def retained = view == 'batch operations' ? compiled.batchOperations() : compiled.model().operations().allowed().get(Operation.GENERATE)
        def snapshot = Set.copyOf(retained)

        when:
        retained.clear()

        then:
        thrown(UnsupportedOperationException)
        retained == snapshot

        where:
        view << ['batch operations', 'operation deliveries']
    }

    def "refuses a #problem compiled plan"(String problem, Set operations, boolean singleRoute, String message) {
        given:
        def original = model()
        def registeredModel = singleRoute
            ? model(deliveries: Set.of(Delivery.SINGLE),
                processing: [original.processing().find { it.id() == SINGLE.processing() }],
                routes: [(SINGLE): original.routes().get(SINGLE)])
            : original
        def supplied = registered(model: registeredModel)
        def log = new RefusalLogCapture()

        when:
        plan(supplied, [batchOperations: operations])

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'batch operations')

        cleanup:
        log?.close()

        where:
        problem                             | operations                                  | singleRoute || message
        'non-creation batch operation' | Set.of(AdmissionOperation.RETRIEVAL) | false || 'Batch operations must be supported creation operations'
        'unsupported inline creation' | Set.of(AdmissionOperation.INLINE_CREATION) | false || 'Batch operations must be supported creation operations'
        'foreign batch operation' | Set.of('foreign') | false || 'Batch operations must be supported creation operations'
        'null batch operation' | [null] as Set | false || 'Batch operations must be supported creation operations'
        'batch write without a batch route' | Set.of(AdmissionOperation.FILE_CREATION) | true || 'Batch operations require a batch route'
    }

    def "refuses to publish a plan whose registered route lacks a #attachment"(MissingAttachment attachment) {
        given:
        def supplied = registered()
        def builder = ProtocolPlan.builder(supplied, ADAPTER)
            .toolNameLimit(64).batchOperations(Set.of(AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION))
            .projection(BATCH, new FixtureProjection(Set.of())).decoder(BATCH, new ReadingFactory())
        switch (attachment) {
            case MissingAttachment.PROJECTION -> builder.decoder(SINGLE, new ReadingFactory())
            case MissingAttachment.DECODER -> builder.projection(SINGLE, new FixtureProjection(Set.of()))
        }

        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Protocol plan requires a projection and decoder for each route'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'protocol plan')

        cleanup:
        log?.close()

        where:
        attachment << MissingAttachment.values()
    }

    def "refuses limit lookup on an unregistered delivery instead of borrowing from the same processing profile"() {
        given:
        def compiled = ProtocolCompiler.compile([provider()], [registered()], BOUNDS).plans().first()
        def route = new OperationRoute(Operation.GENERATE, Delivery.STREAM, SINGLE.processing())
        def scope = new CapabilityScope(route, Optional.empty())

        def log = new RefusalLogCapture()

        when:
        compiled.limits(scope)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Capability scope is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'capability scope')

        cleanup:
        log?.close()

    }



    def "refuses route support with #problem"(String problem, Map<String, Set<SearchMode>> modes) {
        given:


        def log = new RefusalLogCapture()

        when:
        routeSupportBuilder(modes).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Forced search modes must be active encodable modes'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'forced search modes')

        cleanup:
        log?.close()

        where:
        problem                              | modes
        'a forced mode outside encodable modes' | [forcedSearchModes: Set.of(SearchMode.OFFLINE)]
        'OFF in both mode sets'                 | [encodableSearchModes: Set.of(SearchMode.OFF, SearchMode.NETWORK),
                                                   forcedSearchModes: Set.of(SearchMode.OFF)]
    }

    def "interleaves complete records for two exchanges with the same provider item ID and isolated route reception"() {
        given:
        def supplied = registered()
        def ordinary = new ReadingFactory()
        def batch = new ReadingFactory()
        def selected = provider([PROTOCOL]) { plan(it, [decoders: [(SINGLE): ordinary, (BATCH): batch]]) }
        def firstId = new ExchangeId('first-exchange')
        def secondId = new ExchangeId('second-exchange')
        def rendezvous = new CyclicBarrier(2)
        def workers = Executors.newFixedThreadPool(2)

        when:
        def compiled = ProtocolCompiler.compile([selected], [supplied], BOUNDS).plans().first()
        def first = compiled.openDecoder(firstId, SINGLE)
        def second = compiled.openDecoder(secondId, BATCH)
        def firstTask = workers.submit(advance(first, rendezvous, '"first-only"'))
        def secondTask = workers.submit(advance(second, rendezvous, '"second-only"'))
        firstTask.get(DECODER_WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)
        secondTask.get(DECODER_WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)

        then:
        verifyAll {
            ordinary.opened*.exchange*.exchange() == [firstId]
            batch.opened*.exchange*.exchange() == [secondId]
            first.exchange.exchange() == firstId
            second.exchange.exchange() == secondId
            first.exchange.route() == SINGLE
            second.exchange.route() == BATCH
            first.exchange.destination() == supplied.endpoint().destination()
            second.exchange.destination() == supplied.endpoint().destination()
            first.exchange.reception() == supplied.model().routes().get(SINGLE).transport().reception()
            second.exchange.reception() == supplied.model().routes().get(BATCH).transport().reception()
            first.accepted == ['shared-item-id', 'first-only']
            second.accepted == ['shared-item-id', 'second-only']
            first.rejected.isEmpty()
            second.rejected.isEmpty()
        }

        cleanup:
        workers.shutdownNow()
        assert workers.awaitTermination(DECODER_WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)
    }

    def "opens fresh state for each exchange on the same route and rejects trailing data before publishing"() {
        given:
        def factory = new ReadingFactory()
        def selected = provider([PROTOCOL]) { plan(it, [decoders: [(SINGLE): factory]]) }

        when:
        def compiled = ProtocolCompiler.compile([selected], [registered()], BOUNDS).plans().first()
        def first = compiled.openDecoder(new ExchangeId('good-item'), SINGLE)
        def second = compiled.openDecoder(new ExchangeId('trailing-item'), SINGLE)
        first.acceptRecord(utf8('"item-1"'))
        second.acceptRecord(utf8('"item-1" 42'))

        then:
        verifyAll {
            factory.opened*.exchange*.exchange() == [new ExchangeId('good-item'), new ExchangeId('trailing-item')]
            first.accepted == ['item-1']
            first.rejected.isEmpty()
            second.accepted.isEmpty()
            second.rejected == [JsonRecordReader.Problem.RESPONSE_INVALID]
        }
    }

    private static Callable<Void> advance(ProtocolDecoder decoder, CyclicBarrier rendezvous, String secondRecord) {
        {
            decoder.acceptRecord(utf8('"shared-item-id"'))
            rendezvous.await(DECODER_RENDEZVOUS_BUDGET_SECONDS, TimeUnit.SECONDS)
            decoder.acceptRecord(utf8(secondRecord))
            null
        } as Callable<Void>
    }
    def "refuses #scenario route support entries"(String scenario, OperationRoute route, RefusalRule rule, String message) {
        given:
        def builder = ProtocolPlan.builder(registered(), ADAPTER)
        def support = routeSupportBuilder().build()
        builder.routeSupport(SINGLE, support)
        def log = new RefusalLogCapture()

        when:
        builder.routeSupport(route, support)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(rule.label(), 'route support')

        cleanup:
        log?.close()

        where:
        scenario       | route || rule                   | message
        'duplicate'    | SINGLE || RefusalRule.DUPLICATE  | 'Operation route already has compiled facts'
        'unregistered' | new OperationRoute(Operation.GENERATE, Delivery.STREAM, SINGLE.processing()) || RefusalRule.CONSTRAINT | 'Operation route is not registered'
    }

    def "refuses duplicate processing profiles during plan construction"() {
        given:
        def original = model()
        def profiles = original.processing() + original.processing().first()
        def supplied = registered(model: model(processing: profiles))
        def log = new RefusalLogCapture()

        when:
        plan(supplied)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Processing profiles must be unique'
        log.assertRefusal(RefusalRule.DUPLICATE.label(), 'processing profiles')

        cleanup:
        log?.close()
    }

    def "refuses #scenario encodable search modes"(String scenario, Set modes, RefusalRule rule, String message) {
        given:
        def builder = RouteSupport.builder()
        def log = new RefusalLogCapture()

        when:
        builder.encodableSearchModes(modes)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(rule.label(), 'encodable search modes')

        cleanup:
        log?.close()

        where:
        scenario    | modes || rule                       | message
        'oversized' | TraversalGuardedInputs.unreadableSet(SearchMode.values().length + 1) || RefusalRule.LIMIT_EXCEEDED | 'Collection exceeds the construction item limit'
        'foreign'   | Set.of('foreign') || RefusalRule.CONSTRAINT     | 'Search modes must be recognized'
    }

    def "scrubs the decoder factory failure without exposing its exception chain"() {
        given:
        String probe = 'decoder-private-payload'
        def attempted = []
        def factory = { DecodingExchange decoding ->
            attempted.add(decoding.exchange())
            def raw = new IllegalStateException(probe, new IllegalArgumentException(probe))
            raw.addSuppressed(new IllegalArgumentException(probe))
            throw raw
        } as ProtocolDecoderFactory
        def supplied = registered()
        def compiled = plan(supplied, [decoders: [(SINGLE): factory]])
        def exchange = new ExchangeId('decoder-attempt')
        def log = new RefusalLogCapture()

        when:
        compiled.openDecoder(exchange, SINGLE)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Protocol decoder failed'
        failure.cause == null
        failure.suppressed.length == 0
        attempted == [exchange]
        log.assertRefusal(RefusalRule.FAILED.label(), 'protocol decoder', probe)

        cleanup:
        log?.close()
    }

    private enum MissingAttachment {
        PROJECTION, DECODER
    }
}
