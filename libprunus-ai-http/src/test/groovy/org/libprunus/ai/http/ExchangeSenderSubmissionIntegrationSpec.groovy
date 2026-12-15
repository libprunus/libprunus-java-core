package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.http.fixture.TransportTestWait.stopWorkers

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.TransportCancellation
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.TransportConfiguration
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class ExchangeSenderSubmissionIntegrationSpec extends Specification {

    private enum Refusal {
        UNREGISTERED_DESTINATION('an unregistered destination') {
            def original(data) {
                data.original(destination: new DestinationBinding(
                    new EndpointId('unregistered-endpoint'), data.destination.receiver(), data.destination.account()))
            }

            def reception(data) { data.limit }
        },
        MORE_HEADERS('more response headers than the endpoint allows') {
            def reception(data) { ReceptionLimits.builder().headerCount(data.limit.headerCount() + 1).build() }
        },
        LARGER_HEADERS('larger response headers than the endpoint allows') {
            def reception(data) { ReceptionLimits.builder().headerBytes(data.limit.headerBytes() + 1).build() }
        }

        private final String label

        Refusal(String label) {
            this.label = label
        }

        def original(data) { data.original() }

        abstract reception(data)

        @Override
        String toString() { label }
    }

    private enum Change {
        CANCELLATION('cancellation') {
            void apply(cancellation, sender) { cancellation.cancel() }
        },
        FORCE_CLOSE('force close') {
            void apply(cancellation, sender) { sender.close() }
        }

        private final String label

        Change(String label) {
            this.label = label
        }

        abstract void apply(cancellation, sender)

        @Override
        String toString() { label }
    }

    private enum Behaviour {
        RETURNS_NOTHING('returns nothing') {
            def decide() { null }
        },
        THROWS('throws') {
            def decide() { throw new IllegalStateException('probe') }
        }

        private final String label

        Behaviour(String label) {
            this.label = label
        }

        abstract decide()

        @Override
        String toString() { label }
    }

    def "a second submit of a ticket whose first submit is still preparing is refused while the first completes"() {
        given:
        def data = new HttpTransportTestData()
        def entered = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def sender = data.open(trace: { exchangeId ->
            entered.countDown()
            await(release, 'release the first submit')
            Optional.empty()
        } as TransportConfiguration.TraceContextSource)
        def original = data.original()
        def submission = data.submission(sender.tryReserve(original).orElseThrow()).build()
        def workers = Executors.newVirtualThreadPerTaskExecutor()
        data.peer.reply(response(200))

        when:
        def first = workers.submit({ sender.submit(submission) } as Callable)
        await(entered, 'first submit to reach request preparation')
        def second = await(sender.submit(submission).completion().toCompletableFuture())
        release.countDown()
        def firstResult = await(await(first, 'first submit').completion().toCompletableFuture())
        data.closeAndDrain(sender)

        then:
        verifyAll {
            second instanceof TransportExchange.StoppedBeforeHandoff
            second.reason() == HandoffStopReason.ADMISSION
            !second.executeEntered()
            firstResult instanceof TransportExchange.Received
            firstResult.exchange() == original.exchange()
            data.peer.requests*.start() == ["GET ${original.request().path()} HTTP/1.1".toString()]
            data.capacityReturnedOnce()
        }

        cleanup:
        release?.countDown()
        try {
            stopWorkers(workers)
        } finally {
            data?.close()
        }
    }

    def "a submit with #refusal stops before handoff, spends the original and returns the capacity"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = refusal.original(data)
        def reception = refusal.reception(data)
        def ticket = sender.tryReserve(original).orElseThrow()

        when:
        def result = await(sender.submit(data.submission(ticket, reception: reception).build())
            .completion().toCompletableFuture())
        boolean spent = sender.tryReserve(original).isEmpty()
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.StoppedBeforeHandoff
            result.reason() == HandoffStopReason.ADMISSION
            result.handoff() instanceof HandoffEvidence.Unproven
            !result.executeEntered()
            result.exchange() == original.exchange()
            spent
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        refusal << Refusal.values().toList()
    }

    def "a #change while the request is being prepared stops the exchange before handoff as cancelled"() {
        given:
        def data = new HttpTransportTestData()
        def cancellation = new TransportCancellation()
        def interrupt = [:]
        def sender = data.open(trace: { exchangeId ->
            interrupt.action.call()
            Optional.empty()
        } as TransportConfiguration.TraceContextSource)
        interrupt.action = { change.apply(cancellation, sender) }
        def original = data.original(cancellation: cancellation)

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.StoppedBeforeHandoff
            result.reason() == HandoffStopReason.CANCELLED
            !result.executeEntered()
            result.exchange() == original.exchange()
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        change << Change.values().toList()
    }

    def "an unavailable registered credential stops before handoff"() {
        given:
        def data = new HttpTransportTestData()
        CredentialSource source = { request, consumer -> CredentialUseResult.UNAVAILABLE }
        def sender = data.open(registration: data.registration(credentials: true), credentials: source)
        def original = data.original()

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.StoppedBeforeHandoff
            result.reason() == HandoffStopReason.CREDENTIALS
            !result.executeEntered()
            result.exchange() == original.exchange()
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a pre-execute decision that #behaviour is treated as attempt unavailable with zero original execute"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original(notAfter: data.time.instant().plusSeconds(10), preExecute: { behaviour.decide() })

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.NotStarted
            result.reason() == TransportExchange.NotStartedReason.ATTEMPT_UNAVAILABLE
            !result.executeEntered()
            result.exchange() == original.exchange()
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        behaviour << Behaviour.values().toList()
    }

    def "a repeated completion report for a finished exchange leaves the settled capacity outcome untouched"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        data.peer.reply(response(200))
        def exchange = sender.submit(data.submission(sender.tryReserve(original).orElseThrow()).build())
        def result = await(exchange.completion().toCompletableFuture())
        def contradicting = TransportExchange.Result.builder(original).stoppedBeforeHandoff(HandoffStopReason.CANCELLED)

        when:
        sender.exchangeCompleted(exchange, contradicting)
        data.closeAndDrain(sender)

        then:
        noExceptionThrown()
        verifyAll {
            result instanceof TransportExchange.Received
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a repeated shutdown keeps a draining sender open for its issued ticket until the ticket closes"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def holder = sender.tryReserve(data.original()).orElseThrow()

        when:
        sender.shutdown()
        sender.shutdown()
        boolean terminatedWhileHeld = sender.isTerminated()
        boolean refusesNewReservation = sender.tryReserve(data.original()).isEmpty()
        holder.close()
        boolean terminatedAfterClose = sender.awaitTermination(BUDGET)

        then:
        verifyAll {
            !terminatedWhileHeld
            refusesNewReservation
            terminatedAfterClose
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a shutdown after close leaves the sender terminated and refusing reservations"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        closeWithinBudget(sender)

        when:
        sender.shutdown()

        then:
        verifyAll {
            sender.isTerminated()
            sender.tryReserve(data.original()).isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "awaitTermination with no time left reports false while a ticket holds a draining sender open and true after it closes"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def holder = sender.tryReserve(data.original()).orElseThrow()
        sender.shutdown()

        when:
        boolean expiredWhileHeld = sender.awaitTermination(Duration.ZERO)
        holder.close()
        boolean terminatedAfterClose = sender.awaitTermination(BUDGET)

        then:
        verifyAll {
            !expiredWhileHeld
            terminatedAfterClose
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "an expiry callback that arrives after the ticket was spent changes nothing"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def ticket = sender.tryReserve(data.original()).orElseThrow()
        ticket.close()

        when:
        sender.expire(ticket)

        then:
        verifyAll {
            ticket.state == SenderTicket.TicketState.SPENT
            ticket.expiryReason == null
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "an expiry callback that arrives before the original deadline re-arms the ticket and keeps its capacity"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def ticket = sender.tryReserve(data.original(notAfter: data.time.instant().plusSeconds(60))).orElseThrow()

        when:
        sender.expire(ticket)

        then:
        verifyAll {
            ticket.state == SenderTicket.TicketState.ISSUED
            ticket.expiryReason == null
            data.capacity.tryReserve().isEmpty()
        }

        cleanup:
        ticket?.close()
        data?.close()
    }
}
