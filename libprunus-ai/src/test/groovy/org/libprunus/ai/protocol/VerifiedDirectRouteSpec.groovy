package org.libprunus.ai.protocol

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.model
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.pinnedRankPool
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.registeredEndpoint
import static org.libprunus.ai.wire.fixture.WireTestData.frozenRequest

import java.time.Duration
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.ai.outcome.ObservedProcessing
import org.libprunus.ai.outcome.ProcessingEvidenceBasis
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt
import spock.lang.Specification

class VerifiedDirectRouteSpec extends Specification {
    private static final OperationRoute ROUTE = new OperationRoute(Operation.RERANK, Delivery.SINGLE, SINGLE.processing())
    private static final ProcessingId OTHER_PROCESSING = new ProcessingId('neighbor-processing')
    private static final Duration WINDOW = Duration.ofSeconds(1)

    def 'a direct route reads evidence only for its own physical destination and operation route'() {
        given:
        def endpoint = registeredEndpoint()
        def model = model(routes: [(ROUTE): model().routes()[SINGLE]])
        def receiver = sameReceiver ? endpoint.destination() : new DestinationBinding(
            endpoint.destination().endpoint(), new ReceiverId('neighbor'), endpoint.destination().account())
        def original = attempt(route, receiver, model.identity().key())
        def seen = []
        def expected = new ObservedProcessing.Verified(ROUTE.processing(), ProcessingEvidenceBasis.VERIFIED_ROUTE_GUARANTEE)
        def pool = pinnedRankPool(model, ROUTE, endpoint) { supplied ->
            seen.add(supplied.exchange())
            Optional.of(new VerifiedDirectRoute.ProcessingFact(supplied, endpoint.destination(), expected))
        }
        def direct = new VerifiedDirectRoute(pool)

        when:
        def processing = direct.processing(original)

        then:
        verifyAll {
            processing == (accepted ? Optional.of(expected) : Optional.empty())
            seen == (accepted ? [original.exchange()] : [])
        }

        where:
        route                                                                   | sameReceiver || accepted
        ROUTE                                                                   | true         || true
        ROUTE                                                                   | false        || false
        SINGLE                                                                  | true         || false
        new OperationRoute(Operation.RERANK, Delivery.SINGLE, OTHER_PROCESSING) | true         || false
    }

    def 'a response may prove alternate processing but a route guarantee binds only the original route and receiver'() {
        given:
        def endpoint = registeredEndpoint()
        def model = model(routes: [(ROUTE): model().routes()[SINGLE]])
        def original = attempt(ROUTE, endpoint.destination(), model.identity().key())
        def receiver = sameReceiver ? endpoint.destination() : new DestinationBinding(
            endpoint.destination().endpoint(), new ReceiverId('neighbor'), endpoint.destination().account())
        def reported = new ObservedProcessing.Verified(actual, basis)
        def pool = pinnedRankPool(model, ROUTE, endpoint) { supplied ->
            def recorded = sameAttempt ? supplied : OriginalAttempt.builder(PROFILE)
                .model(supplied.model())
                .exchange(supplied.exchange()).route(supplied.route()).operation(supplied.operation())
                .destination(supplied.destination()).request(supplied.request()).window(supplied.window())
                .cancellation(supplied.cancellation()).build()
            Optional.of(new VerifiedDirectRoute.ProcessingFact(recorded, receiver, reported))
        }
        def direct = new VerifiedDirectRoute(pool)

        when:
        def processing = direct.processing(original)

        then:
        processing == (accepted ? Optional.of(reported) : Optional.empty())

        where:
        basis                                           | actual             | sameAttempt | sameReceiver || accepted
        ProcessingEvidenceBasis.VERIFIED_ROUTE_GUARANTEE | ROUTE.processing() | true        | true         || true
        ProcessingEvidenceBasis.TRUSTED_RESPONSE        | OTHER_PROCESSING   | true        | true         || true
        ProcessingEvidenceBasis.VERIFIED_ROUTE_GUARANTEE | OTHER_PROCESSING   | true        | true         || false
        ProcessingEvidenceBasis.TRUSTED_RESPONSE        | ROUTE.processing() | false       | true         || false
        ProcessingEvidenceBasis.TRUSTED_RESPONSE        | ROUTE.processing() | true        | false        || false
    }

    private static OriginalAttempt attempt(OperationRoute route, DestinationBinding receiver, ModelKey modelKey) {
        OriginalAttempt.builder(PROFILE).exchange(new ExchangeId('kite-ranking')).route(route)
            .model(modelKey)
            .operation(AdmissionOperation.SINGLE).destination(receiver).request(frozenRequest())
            .window(ControlledWindow.starting(WINDOW, { 0L })).cancellation(CancellationSignal.none()).build()
    }
}
