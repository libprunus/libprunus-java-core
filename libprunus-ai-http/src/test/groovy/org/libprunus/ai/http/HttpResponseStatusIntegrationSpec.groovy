package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.deferredAccept
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpPeer.write
import static org.libprunus.ai.http.fixture.HttpTransportTestData.transportBounds
import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget

import java.util.concurrent.Callable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.LongSupplier
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.outcome.TransportEvidence
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.routing.FirstWriteObservation
import org.libprunus.ai.routing.FirstWriteWatch
import spock.lang.Specification

class HttpResponseStatusIntegrationSpec extends Specification {
    def "outcome evidence records exactly the valid statuses at both edges"() {
        when:
        def evidence = TransportEvidence.builder().status(status).build()

        then:
        verifyAll {
            evidence.status() == Optional.of(status)
            evidence.problems().isEmpty()
        }

        where:
        status << [100, 599]
    }

    def "outcome evidence rejects adjacent status #status without recording it"() {
        given:
        def evidence = TransportEvidence.builder().status(200)

        when:
        evidence.status(status)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid HTTP response status'
        evidence.build().status() == Optional.of(200)

        where:
        status << [99, 600]
    }

    def "the live receiver ignores status 100 and publishes the final status 599 once"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        data.peer.reply('HTTP/1.1 100 Continue\r\nX-Interim: skip\r\n\r\n' +
            response(599, 'X-Final: present\r\n'))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.evidence().status() == Optional.of(599)
            data.heads.size() == 1
            data.heads.first().status() == 599
            data.heads.first().headers()*.name().contains('X-Final')
            !data.heads.first().headers()*.name().contains('X-Interim')
            data.records.size() == 1
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "the live receiver terminates after invalid status #status without publishing and returns capacity"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def reply = response(status, 'X-Invalid: discard\r\n')
        data.peer.reply(status == 99 ? reply.replace(' 99 ', ' 099 ') : reply)
        def ticket = sender.tryReserve(original).orElseThrow()

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        def result = await(exchange.completion().toCompletableFuture(), 'invalid response status completion')

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.executeEntered()
            result.evidence().status().isEmpty()
            result.recordsAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            data.heads.isEmpty()
            data.records.isEmpty()
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        try {
            closeWithinBudget(sender)
            if (sender != null && !sender.isTerminated()) {
                withinBudget('close resources of the interrupted exchange', {
                    sender.@assembly.close()
                    sender.@assembly.awaitWorkers()
                    null
                } as Callable<Void>)
            }
        } finally {
            data?.close()
        }

        where:
        status << [99, 600]
    }

    def "a clock failure while forming a refused response result completes with conservative evidence and retires capacity"() {
        given:
        def data = new HttpTransportTestData(transportBounds().build(), deferredAccept())
        def clockUnavailable = new AtomicBoolean()
        def failedReads = new AtomicInteger()
        def closedWatches = new AtomicInteger()
        def sender = data.open(firstWrite: { _, observer ->
            Optional.of({ closedWatches.incrementAndGet() } as FirstWriteWatch)
        } as FirstWriteObservation)
        def clock = {
            if (clockUnavailable.get()) {
                failedReads.incrementAndGet()
                throw new IllegalStateException('Original call clock unavailable')
            }
            data.time.nanoTime()
        } as LongSupplier
        def deadline = data.time.instant().plus(BUDGET)
        def original = data.original(window: ControlledWindow.starting(BUDGET, clock), notAfter: deadline)
        def ticket = sender.tryReserve(original).orElseThrow()
        data.peer.reply { OutputStream output ->
            clockUnavailable.set(true)
            write(output, response(600, 'X-Invalid: discard\r\n'))
        }

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        data.peer.startAccepting()
        def result = await(exchange.completion().toCompletableFuture(), 'result fallback completion')
        def capacityRetired = data.capacityReturnedOnce()
        data.closeAndDrain(sender)

        then:
        verifyAll {
            failedReads.get() == 1
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.notAfter() == Optional.of(deadline)
            result.executeEntered()
            result.handoff() instanceof HandoffEvidence.Unproven
            result.evidence().problems() == Set.of(ObservationProblem.RESPONSE_INVALID, ObservationProblem.TRANSPORT_UNKNOWN)
            result.evidence().status().isEmpty()
            result.evidence().retryAfter().isEmpty()
            result.wireBytesAdmitted() == 0
            result.decodedBytesAdmitted() == 0
            result.recordsAdmitted() == 0
            result.receiveStop().isEmpty()
            data.heads.isEmpty()
            data.records.isEmpty()
            data.peer.requests.size() == 1
            capacityRetired
            closedWatches.get() == 1
        }

        cleanup:
        data?.close()
    }
}
