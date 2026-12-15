package org.libprunus.ai.http

import java.time.InstantSource
import java.util.function.LongSupplier
import org.libprunus.ai.http.SenderTicket.TicketState
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.TransportCancellation
import spock.lang.Specification

class SenderTicketSpec extends Specification {

    private static SenderTicket ticketOf(
        HttpTransportTestData data, ExchangeSender sender, TransportCancellation cancellation, reservation) {
        def original = data.original(cancellation: cancellation)
        def window = new SubmissionWindow(original, data.time::instant as InstantSource, data.time::nanoTime as LongSupplier)
        new SenderTicket(sender, original, window, reservation)
    }

    def "watching a signal that is already cancelled retires the ticket as cancelled, and returns its capacity"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def cancellation = new TransportCancellation()
        cancellation.cancel()
        def reservation = data.capacity.tryReserve().orElseThrow()
        def ticket = ticketOf(data, sender, cancellation, reservation)

        when:
        ticket.watchCancellation()

        then:
        verifyAll {
            ticket.state == TicketState.CANCELLED
            data.capacityReturnedOnce()
        }

        cleanup:
        reservation?.close()
        data?.close()
    }

    def "disarming a watched and armed ticket makes a later cancellation leave it issued with its capacity held"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def cancellation = new TransportCancellation()
        def reservation = data.capacity.tryReserve().orElseThrow()
        def ticket = ticketOf(data, sender, cancellation, reservation)
        ticket.arm()
        ticket.watchCancellation()

        when:
        ticket.disarm()
        cancellation.cancel()

        then:
        verifyAll {
            ticket.state == TicketState.ISSUED
            data.capacity.tryReserve().isEmpty()
        }

        cleanup:
        reservation?.close()
        data?.close()
    }

    def "disarming a ticket that was never armed or watched changes nothing and may repeat"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def reservation = data.capacity.tryReserve().orElseThrow()
        def ticket = ticketOf(data, sender, new TransportCancellation(), reservation)

        when:
        ticket.disarm()
        ticket.disarm()

        then:
        noExceptionThrown()
        verifyAll {
            ticket.state == TicketState.ISSUED
            data.capacity.tryReserve().isEmpty()
        }

        cleanup:
        reservation?.close()
        data?.close()
    }
}
