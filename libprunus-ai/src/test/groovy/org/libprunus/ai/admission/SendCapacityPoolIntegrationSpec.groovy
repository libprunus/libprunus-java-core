package org.libprunus.ai.admission

import static org.libprunus.ai.credential.fixture.FixtureWorkers.result
import static org.libprunus.ai.credential.fixture.FixtureWorkers.usingWorkers
import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.awaitSignal

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.LongSupplier
import spock.lang.Specification

class SendCapacityPoolIntegrationSpec extends Specification {
    private static final long PARK_UNTIL_SIGNALLED_NANOS = Duration.ofHours(1).toNanos()

    def "a waiter that expires when woken by a closing reservation relays capacity to the other waiter"() {
        given:
        def pool = SendCapacityPool.create(1)
        def held = pool.tryReserve().orElseThrow()
        def expiringParked = new CountDownLatch(1)
        def patientParked = new CountDownLatch(1)
        def released = new AtomicBoolean()
        LongSupplier expiringAfterWake = {
            expiringParked.countDown()
            released.get() ? 0L : PARK_UNTIL_SIGNALLED_NANOS
        } as LongSupplier
        LongSupplier patient = {
            patientParked.countDown()
            PARK_UNTIL_SIGNALLED_NANOS
        } as LongSupplier

        when:
        def outcomes = usingWorkers { workers ->
            def expiring = workers.start('expiring-waiter', { pool.awaitReservation(expiringAfterWake) } as Callable)
            awaitParked(pool, expiringParked)
            def patientWaiter = workers.start('patient-waiter', { pool.awaitReservation(patient) } as Callable)
            awaitParked(pool, patientParked)
            released.set(true)
            held.close()
            def relayed = result(patientWaiter)
            [relayed: relayed, expired: result(expiring)]
        }

        then:
        verifyAll {
            outcomes.relayed.isPresent()
            outcomes.expired.isEmpty()
            pool.tryReserve().isEmpty()
        }

        cleanup:
        outcomes?.relayed?.ifPresent { it.close() }
    }

    def "closing two reservations lets two parked waiters reserve without a broadcast"() {
        given:
        def pool = SendCapacityPool.create(2)
        def first = pool.tryReserve().orElseThrow()
        def second = pool.tryReserve().orElseThrow()
        def firstParked = new CountDownLatch(1)
        def secondParked = new CountDownLatch(1)
        LongSupplier firstWaiter = {
            firstParked.countDown()
            PARK_UNTIL_SIGNALLED_NANOS
        } as LongSupplier
        LongSupplier secondWaiter = {
            secondParked.countDown()
            PARK_UNTIL_SIGNALLED_NANOS
        } as LongSupplier

        when:
        def reservations = usingWorkers { workers ->
            def one = workers.start('first-waiter', { pool.awaitReservation(firstWaiter) } as Callable)
            def two = workers.start('second-waiter', { pool.awaitReservation(secondWaiter) } as Callable)
            awaitParked(pool, firstParked, secondParked)
            first.close()
            second.close()
            [result(one), result(two)]
        }

        then:
        verifyAll {
            reservations.every { it.isPresent() }
            pool.tryReserve().isEmpty()
        }

        cleanup:
        reservations?.each { it.ifPresent { reservation -> reservation.close() } }
    }

    def "shutdown wakes every parked waiter and each leaves without a reservation"() {
        given:
        def pool = SendCapacityPool.create(1)
        def held = pool.tryReserve().orElseThrow()
        def parked = [new CountDownLatch(1), new CountDownLatch(1), new CountDownLatch(1)]
        def shutdown = new AtomicBoolean()
        def waiterSuppliers = parked.collect { latch ->
            { ->
                latch.countDown()
                shutdown.get() ? 0L : PARK_UNTIL_SIGNALLED_NANOS
            } as LongSupplier
        }

        when:
        def outcomes = usingWorkers { workers ->
            def tasks = waiterSuppliers.withIndex().collect { supplier, index ->
                workers.start("waiter-${index}".toString(), { pool.awaitReservation(supplier) } as Callable)
            }
            awaitParked(pool, *parked)
            shutdown.set(true)
            pool.wakeWaiters()
            tasks.collect { result(it) }
        }

        then:
        verifyAll {
            outcomes.size() == parked.size()
            outcomes.every { it.isEmpty() }
            pool.tryReserve().isEmpty()
        }

        cleanup:
        held?.close()
    }

    private static void awaitParked(SendCapacityPool pool, CountDownLatch... entered) {
        entered.each { latch -> awaitSignal(latch, 'a waiter to reach the pool') }
        // A waiter holds the monitor from its first supplier read until it parks, so owning it proves every waiter waits.
        synchronized (pool) {
        }
    }
}
