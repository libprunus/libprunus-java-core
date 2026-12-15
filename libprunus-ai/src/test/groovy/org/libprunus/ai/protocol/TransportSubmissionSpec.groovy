package org.libprunus.ai.protocol

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.protocol.fixture.CallPolicyTestData.originalAttempt
import static org.libprunus.ai.wire.ReceiveBoundary.Format.JSON
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT
import static org.libprunus.ai.wire.fixture.WireTestData.frozenRequest

import java.time.Duration
import java.time.Instant
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Field
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Policy
import spock.lang.Specification

class TransportSubmissionSpec extends Specification {

    def "submission retains its ticket and receive profile with connection authorization off by default"() {
        given:
        def ticket = {} as TransportSubmission.Ticket
        def reception = ReceptionLimits.builder().build()
        def response = [head: { ignored -> ACCEPT }, record: { ignored -> ACCEPT }] as TransportExchange.ResponseSink

        when:
        def submission = TransportSubmission.builder(PROFILE).ticket(ticket)
            .reception(reception).format(JSON).response(response).build()

        then:
        verifyAll {
            submission.ticket().is(ticket)
            submission.response().is(response)
            submission.reception().is(reception)
            submission.format() == JSON
            submission.connectionAuthorization().isEmpty()
            submission.slot().isEmpty()
        }
    }

    def "submission without a ticket refuses before invoking its response sink"() {
        given:
        def reception = ReceptionLimits.builder().build()
        def deliveries = []
        def response = [
            head: { head -> deliveries << head; ACCEPT },
            record: { record -> deliveries << record; ACCEPT }
        ] as TransportExchange.ResponseSink

        when:
        TransportSubmission.builder(PROFILE).reception(reception).format(JSON).response(response).build()

        then:
        thrown(IllegalArgumentException)
        deliveries.isEmpty()
    }

    def "a received result belongs only to the physical attempt even when every input is reused"() {
        given:
        def window = CallWindow.starting(Duration.ofSeconds(1))
        def request = frozenRequest()
        def make = {
            TransportSubmission.OriginalAttempt.builder(PROFILE).exchange(new ExchangeId('reused'))
                .model(new ModelKey('policy-model'))
                .route(new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('one')))
                .operation(AdmissionOperation.SINGLE).destination(destination()).request(request)
                .window(window).cancellation(CancellationSignal.none()).build()
        }
        def original = make()
        def neighbor = make()

        when:
        def received = TransportExchange.Result.builder(original).received()

        then:
        received.belongsTo(original)
        !received.belongsTo(neighbor)
    }

    def "the caller-issued handle retains original inputs and permits just one reservation claim"() {
        given:
        def id = new ExchangeId('original-exchange')
        def route = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('processing-id'))
        def binding = destination()
        def cancellation = CancellationSignal.none()
        def request = frozenRequest()
        def window = CallWindow.starting(Duration.ofSeconds(1))
        def deadline = Instant.parse('2026-01-02T03:04:05Z')

        when:
        def original = TransportSubmission.OriginalAttempt.builder(PROFILE).exchange(id).route(route)
            .model(new ModelKey('policy-model'))
            .operation(AdmissionOperation.SINGLE).destination(binding).request(request)
            .window(window).cancellation(cancellation).notAfter(deadline).build()
        def first = original.reserveOnce()
        def duplicate = original.reserveOnce()

        then:
        verifyAll {
            first
            !duplicate
            original.exchange().is(id)
            original.route().is(route)
            original.destination().is(binding)
            original.request().is(request)
            original.window().is(window)
            original.cancellation().is(cancellation)
            original.notAfter() == Optional.of(deadline)
            original.preExecute().isEmpty()
            original.@offered == null
        }
    }

    def 'the original attempt carries the offered policy and its value object by identity'() {
        given:
        def policy = new Policy<String>(Field, PROFILE, { String values, CallPolicy.Sink<Field> sink ->
            sink.put(Field.ACCOUNT, values)
        })
        def values = 'account-value'
        def builder = originalAttempt()

        when:
        def attempt = builder.callValues(policy, values).build()

        then:
        verifyAll {
            attempt.@offered.policy().is(policy)
            attempt.@offered.values().is(values)
            attempt.request().headers().empty
        }
    }
}
