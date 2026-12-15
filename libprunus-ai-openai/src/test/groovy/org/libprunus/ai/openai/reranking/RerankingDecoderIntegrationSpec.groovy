package org.libprunus.ai.openai.reranking

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.generation
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.*

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.time.Duration
import java.time.Instant
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.identity.*
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.openai.registration.fixture.RerankingFixture
import org.libprunus.ai.outcome.*
import org.libprunus.ai.protocol.*
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.Reranking
import org.libprunus.ai.request.RouteSelection
import org.libprunus.ai.routing.*
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import org.libprunus.ai.wire.HttpMethod
import org.libprunus.ai.wire.ReceiveBoundary
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class RerankingDecoderIntegrationSpec extends Specification {
    private static final ExchangeId EXCHANGE = new ExchangeId('attempt')
    private static final ExchangeId FOREIGN = new ExchangeId('neighbor')
    private static final ObservedProcessing.Verified PROCESSING =
        new ObservedProcessing.Verified(ROUTE.processing(), ProcessingEvidenceBasis.VERIFIED_ROUTE_GUARANTEE)
    private static final Map PAYLOAD = [object: 'list', model: MODEL,
        results: [[index: 0, relevance_score: 0.5, rank: 1]], usage: [prompt_tokens: 3]]
    private static final Bytes BODY = payload(PAYLOAD)
    private static final String JSON = 'application/json'
    private static final ReceptionLimits LIMITS = ReceptionLimits.builder().recordBytes(LIMIT).records(2).build()

    private enum Framing { FRESH, BEFORE_HEAD, REPEATED_HEAD, NAMED_EVENT, REPEATED_RECORD, RECORD_LIMIT, DECODED_LIMIT }
    private enum Proof { MATCHING, NO_TERMINAL, FOREIGN_ENCODING, FOREIGN_REQUEST, FOREIGN_EXCHANGE, FOREIGN_DESTINATION,
        FOREIGN_ROUTE, FOREIGN_ATTEMPT, NO_EXECUTE, NO_HANDOFF, FOREIGN_HANDOFF, OTHER_STATUS,
        RECEIPT_PROBLEMS, NO_EOF }
    private enum Selection { PLAN, MODEL, DELIVERY, PROCESSING, CACHE, OPERATION }

    def 'the verified ranker processing claim belongs only to the original operation route and receiver'() {
        given:
        def plan = compilePlan()
        def prepared = encode(plan)
        def supplied = attempt(prepared, proof, operation)

        when:
        def observation = prepared.projection().processing(supplied)

        then:
        observation == (expected ? Optional.of(PROCESSING) : Optional.empty())

        where:
        proof                     | operation                 || expected
        Proof.MATCHING            | AdmissionOperation.SINGLE || true
        Proof.MATCHING            | AdmissionOperation.STATUS || false
        Proof.FOREIGN_ROUTE       | AdmissionOperation.SINGLE || false
        Proof.FOREIGN_DESTINATION | AdmissionOperation.SINGLE || false
    }

    def 'reranking writes a complete request only within the exact JSON byte budget'() {
        given:
        def plan = compilePlan()
        def projection = plan.projection(ROUTE)
        def input = input(plan, '北', ['é', '\\"sample'], 1)
        def wire = [model: MODEL, query: '北', documents: ['é', '\\"sample'], top_n: 2]
        int size = '{"model":"local-ranker","query":"北","documents":["é","\\\\\\"sample"],"top_n":2}'.getBytes(UTF_8).length

        when:
        def encoded = projection.encode(input, new SingleCallProjection.Budget(size + delta, Optional.empty()))

        then:
        verifyAll {
            if (fits) {
                assert encoded instanceof RerankingRequest.Prepared
                assert encoded.request().method() == HttpMethod.POST
                assert encoded.request().body().size() == size
                assert new JsonSlurper().parse(encoded.request().body().toArray()) == wire
                assert encoded.resultLimit() == 1
            } else {
                assert encoded == new SingleCallProjection.Encoding.TooLarge()
            }
        }

        where:
        delta || fits
        0     || true
        -1    || false
        -15   || false
        -28   || false
        -40   || false
        -47   || false
        -57   || false
        -64   || false
    }

    def 'a separate compiled plan or selection cannot borrow an original reranking encoder'() {
        given:
        def plan = compilePlan()
        def original = input(plan, 'catalog', ['entry'], 1).request()
        def route = original.route()
        def differentModel = new ModelIdentity(new ModelKey('neighbor'), route.model().revision(), route.model().descriptor())
        def selection = RouteSelection.builder().model(change == Selection.MODEL ? differentModel : route.model())
            .delivery(change == Selection.DELIVERY ? Delivery.STREAM : route.delivery())
            .processing(change == Selection.PROCESSING ? new ProcessingId('other') : route.processing()).build()
        def request = CallRequest.builder().route(selection).cache(CacheIntent.DISABLED).input(original.input())
        if (change == Selection.CACHE) request.cache(CacheIntent.REUSE).partition(CachePartition.of(payload('ledger')))
        if (change == Selection.OPERATION) request.input(generation())
        def supplied = new SingleCallProjection.Input(change == Selection.PLAN ? compilePlan() : plan,
            request.build(), Optional.empty(), [], [])
        def budget = new SingleCallProjection.Budget(LIMIT, Optional.empty())
        def projection = plan.projection(ROUTE)

        when:
        projection.encode(supplied, budget)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Request does not match the compiled reranking route'
        projection.encode(input(plan, 'catalog', ['entry'], 1), budget).request().path() == '/v1/rerank'

        where:
        change << Selection.values()
    }

    def 'only one correctly framed JSON response can complete a reranking exchange'() {
        given:
        def plan = compilePlan()
        def prepared = encode(plan)
        def decoder = whenFraming == Framing.RECORD_LIMIT || whenFraming == Framing.DECODED_LIMIT ?
            new RerankingDecoder(new DecodingExchange(EXCHANGE, ROUTE, DESTINATION,
                ReceptionLimits.builder().recordBytes(whenFraming == Framing.RECORD_LIMIT ? BODY.size() - 1 : BODY.size())
                    .decodedBytes(BODY.size() - 1).records(1).build()), prepared.projection()) : plan.openDecoder(EXCHANGE, ROUTE)
        def response = head(status, media)
        def original = attempt(prepared)
        def result = receipt(original, BODY, Proof.MATCHING)
        def observations = observations(result)

        when:
        def disposition = switch (whenFraming) {
            case Framing.BEFORE_HEAD -> decoder.record(raw(BODY))
            case Framing.REPEATED_HEAD -> {
                assert decoder.head(response) == ACCEPT
                yield decoder.head(response)
            }
            case Framing.NAMED_EVENT -> {
                assert decoder.head(response) == ACCEPT
                yield decoder.record(new ReceiveBoundary.ReceivedRecord(BODY, Optional.of('rank')))
            }
            case Framing.REPEATED_RECORD -> {
                assert decoder.head(response) == ACCEPT
                assert decoder.record(raw(BODY)) == ACCEPT
                yield decoder.record(raw(BODY))
            }
            case Framing.FRESH, Framing.RECORD_LIMIT, Framing.DECODED_LIMIT -> {
                def opened = decoder.head(response)
                yield opened == ACCEPT ? decoder.record(raw(BODY)) : opened
            }
        }
        def decoded = decoder.finish(original, result, prepared, { false }, observations)

        then:
        verifyAll {
            disposition == expected
            decoded.continuation().isEmpty()
            if (expected == ACCEPT) {
                assert decoded.outcome().answer().value().documents() == [new RankedDocument(0, 0.5G)]
                assert decoded.outcome().evidence().usage().quantity(Dimension.TOTAL_INPUT).value() == 3L
            } else {
                assert decoded.outcome() instanceof CallOutcome.Uncertain
                assert decoded.outcome().evidence().usage().quantity(Dimension.TOTAL_INPUT) instanceof Quantity.Unreported
            }
        }

        where:
        whenFraming             | status | media                                || expected
        Framing.FRESH          | 200    | [JSON]                               || ACCEPT
        Framing.FRESH          | 200    | ['Application/JSON; Charset=UTF-8']   || ACCEPT
        Framing.FRESH          | 200    | ['application/json; charset=UTF-16'] || STOP
        Framing.FRESH          | 200    | ['text/plain']                       || STOP
        Framing.FRESH          | 200    | []                                   || STOP
        Framing.FRESH          | 200    | [JSON, JSON]                         || STOP
        Framing.FRESH          | 206    | [JSON]                               || STOP
        Framing.BEFORE_HEAD    | 200    | [JSON]                               || STOP
        Framing.REPEATED_HEAD  | 200    | [JSON]                               || STOP
        Framing.NAMED_EVENT    | 200    | [JSON]                               || STOP
        Framing.REPEATED_RECORD | 200    | [JSON]                              || STOP
        Framing.RECORD_LIMIT   | 200    | [JSON]                               || STOP
        Framing.DECODED_LIMIT  | 200    | [JSON]                               || STOP
    }

    def 'original completion requires #proof evidence before releasing ranking and usage'() {
        given:
        def plan = compilePlan()
        def prepared = encode(plan)
        def decoder = plan.openDecoder(EXCHANGE, ROUTE)
        assert decoder.head(head(200, [JSON])) == ACCEPT
        def original = attempt(prepared, proof)
        def result = receipt(proof == Proof.FOREIGN_ATTEMPT ? attempt(prepared) : original, BODY, proof, decoder)
        def originalEvidence = observations(result)
        def encoding = proof == Proof.FOREIGN_ENCODING ? encode(compilePlan()) : prepared

        when:
        def decoded = decoder.finish(original, result, encoding, { false }, originalEvidence)

        then:
        verifyAll {
            decoded.exchange() == EXCHANGE
            decoded.continuation().isEmpty()
            originalEvidence.owns(decoded.outcome())
            if (proof == Proof.MATCHING) {
                assert decoded.outcome().answer().value().documents() == [new RankedDocument(0, 0.5G)]
                assert decoded.outcome().evidence().processing() == PROCESSING
            } else {
                assert decoded.outcome() instanceof CallOutcome.Uncertain
                assert decoded.outcome().evidence().processing() instanceof ObservedProcessing.Unverified
                assert decoded.outcome().evidence().usage().quantity(Dimension.TOTAL_INPUT) instanceof Quantity.Unreported
            }
        }

        where:
        proof << Proof.values()
    }

    def 'only a successful reranking envelope can release token usage and a verified outcome'() {
        given:
        def plan = compilePlan()
        def prepared = encode(plan)
        def wire = payload(document)
        def decoder = plan.openDecoder(EXCHANGE, ROUTE)
        assert decoder.head(head(200, [JSON])) == ACCEPT
        def original = attempt(prepared)
        def result = receipt(original, wire, Proof.MATCHING, decoder)

        when:
        def decoded = decoder.finish(original, result, prepared, { false }, observations(result))

        then:
        verifyAll {
            if (accepted) {
                assert decoded.outcome() instanceof CallOutcome.Answered
                assert decoded.outcome().evidence().usage().quantity(Dimension.TOTAL_INPUT).value() == 3L
                assert decoded.outcome().answer() == (valid ? new ExecutedAnswer.Candidate(new Answer.Ranking([new RankedDocument(0, 0.5G)])) :
                    new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID))
            } else {
                assert decoded.outcome() instanceof CallOutcome.Uncertain
                assert decoded.outcome().evidence().usage().quantity(Dimension.TOTAL_INPUT) instanceof Quantity.Unreported
            }
        }

        where:
        document                         || accepted | valid
        PAYLOAD + [error: null]           || true     | true
        PAYLOAD + [results: [null]]       || true     | false
        PAYLOAD + [error: [code: 'busy']] || false    | false
        PAYLOAD + [object: 1]             || false    | false
        PAYLOAD + [object: 'ranking']     || false    | false
        PAYLOAD + [model: 1]              || false    | false
        PAYLOAD + [model: 'different']    || false    | false
        PAYLOAD + [results: [:]]          || false    | false
        [object: 'list', model: MODEL, usage: [prompt_tokens: 3]] || false | false
        []                                || false    | false
    }

    def 'a record handed past the receive boundary is refused and leaves the exchange uncertain'() {
        given:
        def plan = compilePlan()
        def prepared = encode(plan)
        def decoder = plan.openDecoder(EXCHANGE, ROUTE)
        assert decoder.head(head(200, [JSON])) == ACCEPT
        def original = attempt(prepared)
        def result = receipt(original, BODY, Proof.MATCHING)

        when:
        decoder.acceptRecord(BODY)
        def later = decoder.record(raw(BODY))
        def decoded = decoder.finish(original, result, prepared, { false }, observations(result))

        then:
        verifyAll {
            later == STOP
            decoded.outcome() instanceof CallOutcome.Uncertain
            decoded.outcome().evidence().usage().quantity(Dimension.TOTAL_INPUT) instanceof Quantity.Unreported
        }
    }

    private static ProtocolPlan compilePlan() {
        def model = RerankingFixture.model()
        def endpoint = EndpointRegistration.builder().destination(DESTINATION).origin(URI.create('https://example.org'))
            .authentication(EndpointAuthentication.none())
            .region('local').sendDomain(new SendDomain('send')).quotaDomain(new QuotaDomain('quota')).cacheDomain(DOMAIN)
            .isolation(CacheIsolation.SHARED).connectTimeout(Duration.ofSeconds(5)).build()
        def pool = new VerifiedDirectRoute.RankPool(model, ROUTE, endpoint.origin(), DESTINATION, 'b11556',
            { original -> Optional.of(new VerifiedDirectRoute.ProcessingFact(original, DESTINATION, PROCESSING)) })
        def registration = ProtocolRegistration.builder().model(model).endpoint(endpoint)
            .directRoutes({ id, route -> Optional.of(pool) }).build()
        ProtocolCompiler.compile([OpenAi.protocols()], [registration], PROFILE).plans().first()
    }

    private static RerankingRequest.Prepared encode(ProtocolPlan plan, String query = 'catalog') {
        plan.projection(ROUTE).encode(input(plan, query, ['entry'], 1),
            new SingleCallProjection.Budget(LIMIT, Optional.empty()))
    }

    private static SingleCallProjection.Input input(ProtocolPlan plan, String query, List<String> documents, int limit) {
        def request = CallRequest.builder().route(RouteSelection.builder().model(plan.model().identity())
            .delivery(Delivery.SINGLE).processing(ROUTE.processing()).build())
            .cache(CacheIntent.DISABLED).input(new Reranking(query, documents, limit)).build()
        new SingleCallProjection.Input(plan, request, Optional.empty(), [], [])
    }

    private static TransportSubmission.OriginalAttempt attempt(RerankingRequest.Prepared prepared, Proof proof = Proof.MATCHING,
                                                               AdmissionOperation operation = AdmissionOperation.SINGLE) {
        def route = proof == Proof.FOREIGN_ROUTE ? new OperationRoute(ROUTE.operation(), ROUTE.delivery(), new ProcessingId('neighbor')) : ROUTE
        def destination = proof == Proof.FOREIGN_DESTINATION ?
            new DestinationBinding(DESTINATION.endpoint(), new ReceiverId('neighbor'), DESTINATION.account()) : DESTINATION
        TransportSubmission.OriginalAttempt.builder(PROFILE).exchange(proof == Proof.FOREIGN_EXCHANGE ? FOREIGN : EXCHANGE)
            .model(RerankingFixture.model().identity().key())
            .route(route).operation(operation).destination(destination)
            .request(proof == Proof.FOREIGN_REQUEST ? encode(compilePlan(), 'neighbor').request() : prepared.request())
            .window(ControlledWindow.starting(Duration.ofSeconds(1), { 0L })).cancellation(CancellationSignal.none()).build()
    }

    private static TransportExchange.Received receipt(TransportSubmission.OriginalAttempt original, Bytes wire, Proof proof,
                                                              SingleCallDecoder decoder = null) {
        def boundary = ReceiveBoundary.open(ReceiveBoundary.Format.JSON, LIMITS) { record ->
            decoder == null ? ACCEPT : decoder.record(record)
        }
        if (proof != Proof.NO_TERMINAL) {
            boundary.acceptWire(wire.asReadOnlyBuffer(), boundary::acceptDecoded)
        }
        if (proof != Proof.NO_EOF) boundary.finish()
        def evidence = TransportEvidence.builder().status(proof == Proof.OTHER_STATUS ? 206 : 200)
        if (proof == Proof.RECEIPT_PROBLEMS) evidence.problems(Set.of(ObservationProblem.ORDER_INVALID))
        def result = TransportExchange.Result.builder(original).evidence(evidence.build()).receiveLedger(boundary)
        if (proof != Proof.NO_EXECUTE) result.executeEntered()
        if (proof != Proof.NO_HANDOFF) result.handoff(new HandoffEvidence.Proven(
            proof == Proof.FOREIGN_HANDOFF ? FOREIGN : original.exchange(), HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH))
        result.received()
    }

    private static OriginalObservations observations(TransportExchange.Received result) {
        new OriginalObservations(EXCHANGE, result.evidence(), OriginalObservations.Eligibility.RECEIVED_COMPLETION, null)
    }

    private static TransportExchange.ResponseHead head(int status, List<String> media) {
        def headers = ReceivedHeaders.builder(LIMITS).accept('Date', 'Mon, 01 Jun 2026 00:00:00 GMT')
        media.each { headers.accept('Content-Type', it) }
        TransportExchange.ResponseHead.builder(PROFILE).status(status).headers(headers.build()).observedAt(Instant.EPOCH).build()
    }

    private static ReceiveBoundary.ReceivedRecord raw(Bytes body) {
        new ReceiveBoundary.ReceivedRecord(body, Optional.empty())
    }

    private static Bytes payload(Object document) { Bytes.copyOf(JsonOutput.toJson(document).getBytes(UTF_8)) }
}
