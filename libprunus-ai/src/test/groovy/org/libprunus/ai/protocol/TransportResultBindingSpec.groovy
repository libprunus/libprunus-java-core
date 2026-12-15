package org.libprunus.ai.protocol

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.outcome.fixture.OutcomeFacts.emptyTemporaryRedirect
import static org.libprunus.ai.wire.fixture.WireTestData.frozenRequest

import java.time.Duration
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.outcome.HandoffStopReason
import spock.lang.Specification

class TransportResultBindingSpec extends Specification {
    def 'a #kind result authenticates only its original attempt when the request and exchange ID are reused'() {
        given:
        def id = new ExchangeId('recording')
        def request = frozenRequest()
        def window = CallWindow.starting(Duration.ofSeconds(1))
        def make = { TransportSubmission.OriginalAttempt.builder(PROFILE).exchange(id).route(SINGLE)
            .model(new ModelKey('policy-model'))
            .operation(AdmissionOperation.SINGLE).destination(destination()).request(request)
            .window(window).cancellation(CancellationSignal.none()).build() }
        def original = make()
        def neighbor = make()
        def builder = TransportExchange.Result.builder(original)
        def limits = ReceptionLimits.builder().build()

        when:
        def result = switch (kind) {
            case Kind.RECEIVED -> builder.received()
            case Kind.NOT_STARTED -> builder.notStarted(TransportExchange.NotStartedReason.ATTEMPT_CLOSED)
            case Kind.STOPPED -> builder.stoppedBeforeHandoff(HandoffStopReason.CREDENTIALS)
            case Kind.UNCERTAIN -> builder.uncertain()
            case Kind.REDIRECTED -> builder.redirected(emptyTemporaryRedirect(id, limits))
        }

        then:
        verifyAll {
            result.belongsTo(original)
            !result.belongsTo(neighbor)
        }

        where:
        kind << Kind.values()
    }

    private enum Kind { RECEIVED, NOT_STARTED, STOPPED, UNCERTAIN, REDIRECTED }
}
