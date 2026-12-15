package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.BUDGET
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.DESTINATION
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.bytes
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.envelope
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.generation
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.registrationFor

import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.function.BiFunction
import java.util.function.UnaryOperator
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.cache.ScopedRouteKey
import org.libprunus.ai.catalog.ModelCatalog
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.ToolNameInput
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.*
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.OriginalObservations
import org.libprunus.ai.outcome.ReceivedHeaders
import org.libprunus.ai.outcome.TransportEvidence
import org.libprunus.ai.protocol.ProtocolCompiler
import org.libprunus.ai.protocol.ProtocolPlan
import org.libprunus.ai.protocol.ProtocolProvider
import org.libprunus.ai.protocol.ProtocolRegistration
import org.libprunus.ai.protocol.SingleCallDecoder
import org.libprunus.ai.protocol.SingleCallProjection
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.protocol.TransportSubmission
import org.libprunus.ai.request.*
import org.libprunus.ai.routing.CachePartition
import org.libprunus.ai.wire.ReceiveBoundary
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonOutput
import org.libprunus.json.JsonWriter

class ResponsesData {
    static final EXCHANGE = new ExchangeId('recording')
    private static final org.libprunus.ai.outcome.SearchExecution NO_HOSTED_SEARCH = null

    static Bytes expectedCountBody(Bytes createBody) {
        def fields = new JsonSlurper().parse(createBody.toArray()) as Map
        def outputLimit = fields.remove('max_output_tokens')
        assert outputLimit != null
        fields.remove('include')
        fields.remove('stream')
        fields.remove('store')
        fields.remove('prompt_cache_key')
        fields.remove('prompt_cache_options')
        JsonWriter.canonical(json(fields), createBody.size(), JsonOutput.bytes(createBody.size())).utf8()
    }

    static def prepare(Map options = [:]) {
        def scenario = scenario(options)
        scenario.problem ?: scenario.input.plan().projection(scenario.operation).encode(scenario.input, scenario.budget)
    }

    static CommittedHistory.Issuer historyIssuer() {
        def catalog = scenario().catalog
        new CommittedHistory.Issuer({ model -> catalog.pinned(model).orElseThrow().semantics() })
    }

    static Map scenario(Map options = [:]) {
        scenario(options) { registration, operation -> ResponsesProtocol.provider() }
    }

    static Map scenario(Map options, BiFunction<ProtocolRegistration, OperationRoute, ProtocolProvider> provider) {
        def operation = new OperationRoute(Operation.GENERATE, options.delivery ?: Delivery.SINGLE, new ProcessingId('selected'))
        def registration = registrationFor(operation, options)
        def compiled = ProtocolCompiler.compile([provider.apply(registration, operation)], [registration], ConstructionBounds.PROFILE)
        def plan = compiled.plans().first()
        def entry = new ModelCatalog.Entry(plan.model(), DESTINATION, plan.adapter(), Bytes.copyOf(new byte[32]))
        def catalog = ModelCatalog.assemble([:], [entry], ConstructionBounds.PROFILE, compiled.namingLimits())
        def generation = generation(options)
        def builder = CallRequest.builder()
            .route(RouteSelection.builder().model(plan.model().identity()).processing(operation.processing()).delivery(operation.delivery()).build())
            .input(generation).cache(CacheIntent.REUSE).partition(CachePartition.of(bytes('partition')))
        def store = options.containsKey('store') ? options.store : false
        if (store != null) {
            builder.storeResponse(store as boolean)
        }
        if (options.annotation != null) {
            builder.annotation(options.annotation)
        }
        def request = builder.build()
        int maximum = options.get('budget', BUDGET)
        def projected = plan.projectRequest(operation, request, maximum)
        if (!(projected instanceof ProtocolPlan.ProjectedRequest)) {
            return [problem: projected]
        }
        def named = generation.tools() instanceof ToolOffer.Offered
            ? generation.tools().tools().collect { tool ->
                new SingleCallProjection.NamedTool(catalog.toolName(plan.model().namingRule(),
                    new ToolNameInput(tool.name(), tool.reference().contentHash(), ConstructionBounds.PROFILE)), tool)
            }.sort { it.wireName() }
            : []
        def input = new SingleCallProjection.Input(plan, request, Optional.of(projected), named, options.replay ?: [])
        def routeKey = options.cacheKey
            ? new ScopedRouteKey(new ScopedRouteKey.Binding(new CacheDomain('automatic'), request.partition()),
                catalog.pinned(plan.model().identity()).get(), generation.tools(), ConstructionBounds.PROFILE,
                { Bytes block -> Bytes.copyOf(MessageDigest.getInstance('SHA-256').digest(block.toArray())) } as UnaryOperator)
            : null
        [input: input, catalog: catalog, operation: operation, routeKey: routeKey, projected: projected, named: named,
         budget: new SingleCallProjection.Budget(maximum, Optional.ofNullable(routeKey))]
    }

    static boolean tooLarge(prepared) {
        prepared == ProtocolPlan.ProjectionProblem.TOO_LARGE || prepared instanceof SingleCallProjection.Encoding.TooLarge
    }

    /** The settled output of an outcome, rebuilt from its public facts only. */
    static ResponsesCompletion.Output settledOutput(CallOutcome outcome) {
        if (outcome instanceof CallOutcome.Answered) {
            return new ResponsesCompletion.Answered(outcome.answer())
        }
        assert outcome instanceof CallOutcome.ToolCalls: "The call is not settled: ${outcome.getClass().simpleName}"
        new ResponsesCompletion.Selected(outcome.choices(), outcome.evidence().accompanyingText().orElse(''))
    }

    static Optional<SingleCallDecoder.VerifiedTurn> retainCompletion(prepared, ResponsesCompletion.Output output,
            List parts, List<SingleCallDecoder.Invocation> invocations = []) {
        def response = json(envelope(output: parts))
        def completion = new ResponsesCompletion(output, ResponsesUsage.read(response, ResponsesUsage.SearchBilling.OFF),
            Optional.empty(), [], [], Optional.empty(), invocations)
        def items = json(parts)
        ResponsesTurn.retain(prepared, completion, items, ResponsesJson.encode(items, BUDGET))
    }

    static boolean settled(CallOutcome outcome) {
        outcome instanceof CallOutcome.Answered || outcome instanceof CallOutcome.ToolCalls
    }

    static CallOutcome replay(prepared, String wire, Map options = [:]) {
        decode(prepared, wire, options).outcome()
    }

    static SingleCallDecoder.Decoded decode(prepared, String wire, Map options = [:]) {
        def delivery = prepared.route().delivery()
        def route = new OperationRoute(Operation.GENERATE, delivery, new ProcessingId('selected'))
        def decoder = (options.decoderPlan ?: prepared.route().plan()).openDecoder(EXCHANGE, route)
        def reception = prepared.route().constraints().transport().reception()
        def framing = delivery == Delivery.STREAM ? ReceiveBoundary.Format.SSE : ReceiveBoundary.Format.JSON
        def media = delivery == Delivery.STREAM ? 'text/event-stream' : 'application/json'
        def receivedHeaders = ReceivedHeaders.builder(reception)
        options.get('headers', [['Content-Type', options.media ?: media]]).each { name, value -> receivedHeaders.accept(name, value) }
        def head = TransportExchange.ResponseHead.builder(ConstructionBounds.PROFILE).status(options.status ?: 200)
            .headers(receivedHeaders.build()).observedAt(Instant.EPOCH).build()
        decoder.head(head)
        if (options.scan != null || options.evidence != null) {
            def scan = options.scan ?: { ignored -> }
            def evidence = options.evidence ?: { identity, observed -> }
            decoder.observe(Optional.of(scan as java.util.function.Consumer), {},
                Optional.of({ observation, recordBytes -> evidence(observation.identity(), observation) } as java.util.function.ObjIntConsumer))
        }
        if (options.direct) {
            decoder.acceptRecord(bytes(wire))
        }
        def boundary = ReceiveBoundary.open(framing, reception) { record ->
            if (options.direct) {
                return ReceiveBoundary.RecordDisposition.ACCEPT
            }
            decoder.record(record)
        }
        boundary.acceptWire(bytes(wire).asReadOnlyBuffer(), boundary::acceptDecoded)
        boundary.finish()
        def attempt = TransportSubmission.OriginalAttempt.builder(ConstructionBounds.PROFILE)
            .model(prepared.route().plan().model().identity().key())
            .exchange(options.exchange ?: EXCHANGE).route(route).operation(AdmissionOperation.SINGLE)
            .destination(DESTINATION).request(prepared.request()).window(ControlledWindow.starting(Duration.ofSeconds(1), { 0L }))
            .cancellation(CancellationSignal.none())
        options.originalAttempt?.call(attempt)
        def original = attempt.build()
        def resultOriginal = original
        if (options.otherDeadline || options.otherAttempt) {
            def neighbor = TransportSubmission.OriginalAttempt.builder(ConstructionBounds.PROFILE)
                .model(original.model())
                .exchange(original.exchange()).route(route).operation(AdmissionOperation.SINGLE)
                .destination(DESTINATION).request(prepared.request()).window(original.window())
                .cancellation(CancellationSignal.none())
            if (options.otherDeadline) {
                neighbor.notAfter(Instant.EPOCH.plusSeconds(1))
            }
            resultOriginal = neighbor.build()
        }
        def result = options.completionProof == null ?
            TransportExchange.Result.builder(resultOriginal).executeEntered().receiveLedger(boundary)
                .handoff(new HandoffEvidence.Proven(original.exchange(), HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH))
                .evidence(TransportEvidence.builder().status(options.status ?: 200).build()).received() :
            options.completionProof.call(resultOriginal, boundary)
        def observations = new OriginalObservations(original.exchange(), result.evidence(),
            OriginalObservations.Eligibility.RECEIVED_COMPLETION,
            prepared.generation().search() instanceof SearchRequest.Off ? NO_HOSTED_SEARCH : org.libprunus.ai.outcome.SearchExecution.UNVERIFIED)
        if (!(result instanceof TransportExchange.Received)) {
            return new SingleCallDecoder.Decoded(original.exchange(), observations.uncertain(), Optional.empty())
        }
        decoder.finish(original, result, prepared, { false }, observations)
    }
}
