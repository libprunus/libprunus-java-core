package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.await

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.LongSupplier
import org.libprunus.ai.admission.SlotAuthority
import org.libprunus.ai.admission.SlotCoordinator
import org.libprunus.ai.admission.SlotReading
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.http.fixture.ExclusiveSlots
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class ExchangeSenderSlotTimeoutIntegrationSpec extends Specification {
    private static final Duration WINDOW = Duration.ofSeconds(5)
    private static final Duration NOT_AFTER = Duration.ofSeconds(30)

    def "a local timeout after the request was written leaves the exclusive hold in place and releases nothing"() {
        given:
        def data = new HttpTransportTestData()
        def candidate = ExclusiveSlots.candidate()
        def physical = candidate.physical()
        def slots = ExclusiveSlots.of(candidate)
        def authority = slots.authority
        def releaseCalls = new AtomicInteger()
        def observedAuthority = [
            hold: { held -> authority.hold(held) },
            held: { key -> authority.held(key) },
            release: { proof -> releaseCalls.incrementAndGet(); authority.release(proof) }
        ] as SlotAuthority
        def coordinator = SlotCoordinator.create(observedAuthority)
        def sender = data.open(slotRegistration: slots.registration, slotCoordinator: coordinator)
        def deadline = data.time.instant().plus(NOT_AFTER)
        def window = ControlledWindow.starting(WINDOW, data.time::nanoTime as LongSupplier)
        def original = data.original(window: window, notAfter: deadline)
        def reservation = authority.hold(slots.request(candidate, original.destination(), original.exchange(), deadline)).reservation()
        def ticket = sender.tryReserve(original).orElseThrow()
        def requestSeen = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        data.peer.reply { OutputStream ignored ->
            requestSeen.countDown()
            await(release, 'peer release after the local timeout')
            false
        }
        data.peer.reply(response(200))

        when:
        def exchange = sender.submit(data.submission(ticket, slot: reservation).build())
        def completion = exchange.completion().toCompletableFuture()
        await(requestSeen, 'request reaching the peer')
        data.time.advance(WINDOW)
        def result = await(completion)
        release.countDown()
        def reading = coordinator.held(physical)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.executeEntered()
            reading == new SlotReading.Held(reservation)
            releaseCalls.get() == 0
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        release?.countDown()
        data?.close()
    }
}
