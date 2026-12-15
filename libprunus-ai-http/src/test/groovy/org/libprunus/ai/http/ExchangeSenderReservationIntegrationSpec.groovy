package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget

import java.time.InstantSource
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.TransportCancellation
import spock.lang.Specification

class ExchangeSenderReservationIntegrationSpec extends Specification {

    private enum Interruption {
        SHUT_DOWN_SENDER('a shut-down sender', 'shut down') {
            void apply(sender, cancellation) { sender.shutdown() }
        },
        CANCELLED_ORIGINAL('a cancelled original', 'cancelled') {
            void apply(sender, cancellation) { cancellation.cancel() }
        }

        final String cause
        final String change

        Interruption(String cause, String change) {
            this.cause = cause
            this.change = change
        }

        abstract void apply(sender, cancellation)
    }

    private enum Entry {
        AWAIT_RESERVATION('awaitReservation') {
            def reserve(sender, original) { sender.awaitReservation(original) }
        },
        TRY_RESERVE('tryReserve') {
            def reserve(sender, original) { sender.tryReserve(original) }
        }

        private final String label

        Entry(String label) {
            this.label = label
        }

        abstract reserve(sender, original)

        @Override
        String toString() { label }
    }

    def "tryReserve refuses #interruption.cause without consuming capacity"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def cancellation = new TransportCancellation()
        def original = data.original(cancellation: cancellation)
        interruption.apply(sender, cancellation)

        when:
        def ticket = sender.tryReserve(original)

        then:
        verifyAll {
            ticket.isEmpty()
            data.capacityReturnedOnce()
            data.peer.bytesSeen.get() == 0
        }

        cleanup:
        data?.close()

        where:
        interruption << Interruption.values().toList()
    }

    def "awaitReservation grants a free slot at once and the ticket returns the capacity when closed"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()

        when:
        def ticket = sender.awaitReservation(data.original())
        boolean heldWhileOpen = data.capacity.tryReserve().isEmpty()
        ticket.orElseThrow().close()

        then:
        verifyAll {
            ticket.isPresent()
            heldWhileOpen
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "awaitReservation refuses #interruption.cause immediately and leaves the capacity free"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def cancellation = new TransportCancellation()
        def original = data.original(cancellation: cancellation)
        interruption.apply(sender, cancellation)

        when:
        def ticket = sender.awaitReservation(original)

        then:
        verifyAll {
            ticket.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        interruption << Interruption.values().toList()
    }

    def "a waiting awaitReservation is granted the slot when the holder closes its ticket"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def holder = sender.tryReserve(data.original()).orElseThrow()
        def waitingTask = startAwaiting(sender, data.original())

        when:
        holder.close()
        def granted = await(waitingTask, 'waiting reservation grant')
        boolean heldByWaiter = data.capacity.tryReserve().isEmpty()
        granted.orElseThrow().close()

        then:
        verifyAll {
            granted.isPresent()
            heldByWaiter
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "cancelling the original wakes a waiting awaitReservation, which gives up while the holder keeps the capacity"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def holder = sender.tryReserve(data.original()).orElseThrow()
        def cancellation = new TransportCancellation()
        def waitingTask = startAwaiting(sender, data.original(cancellation: cancellation))

        when:
        cancellation.cancel()
        def granted = await(waitingTask, 'cancelled waiter to return')
        boolean holderStillHolds = data.capacity.tryReserve().isEmpty()
        holder.close()

        then:
        verifyAll {
            granted.isEmpty()
            holderStillHolds
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "shutdown wakes a waiting awaitReservation, which gives up, and the sender terminates once the holder closes"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def holder = sender.tryReserve(data.original()).orElseThrow()
        def waitingTask = startAwaiting(sender, data.original())

        when:
        sender.shutdown()
        def granted = await(waitingTask, 'shut-down waiter to return')
        boolean drainingWhileHeld = !sender.isTerminated()
        holder.close()
        boolean terminated = sender.awaitTermination(BUDGET)

        then:
        verifyAll {
            granted.isEmpty()
            drainingWhileHeld
            terminated
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a reservation granted while the original is #interruption.change is released and refused at issue (#entry)"() {
        given:
        def data = new HttpTransportTestData()
        def calls = new AtomicInteger()
        def armed = false
        def hooks = [:]
        def fired = new AtomicInteger()
        def clock = {
            if (armed && calls.incrementAndGet() == 2) {
                hooks.interrupt.call()
            }
            data.time.instant()
        } as InstantSource
        def sender = data.open(utc: clock)
        def cancellation = new TransportCancellation()
        hooks.interrupt = {
            fired.incrementAndGet()
            interruption.apply(sender, cancellation)
        }
        def original = data.original(notAfter: data.time.instant().plusSeconds(60), cancellation: cancellation)

        when:
        armed = true
        def ticket = entry.reserve(sender, original)

        then:
        verifyAll {
            fired.get() == 1
            ticket.isEmpty()
            data.capacityReturnedOnce()
            data.peer.bytesSeen.get() == 0
        }

        cleanup:
        data?.close()

        where:
        interruption                  | entry
        Interruption.CANCELLED_ORIGINAL | Entry.AWAIT_RESERVATION
        Interruption.SHUT_DOWN_SENDER   | Entry.AWAIT_RESERVATION
        Interruption.CANCELLED_ORIGINAL | Entry.TRY_RESERVE
    }

    private static FutureTask<Object> startAwaiting(sender, original) {
        def thread = new WaiterThread()
        def task = new FutureTask<Object>({
            thread.value = Thread.currentThread()
            sender.awaitReservation(original)
        } as Callable<Object>)
        Thread.ofPlatform().daemon().start(task)
        withinBudget('awaiting reservation to block', {
            while ((thread.value == null || thread.value.state != Thread.State.TIMED_WAITING) &&
                !Thread.currentThread().isInterrupted()) {
                Thread.yield()
            }
            null
        } as Callable<Void>)
        task
    }

    private static final class WaiterThread {
        volatile Thread value
    }
}
