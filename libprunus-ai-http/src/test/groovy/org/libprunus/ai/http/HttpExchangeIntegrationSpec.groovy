package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.protocol.ConnectionAuthorization.Decision.ALLOW

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.function.LongSupplier
import java.util.function.Supplier
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationRegistration
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.TransportCancellation
import org.libprunus.ai.identity.AccountId
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.routing.FirstWriteFact
import org.libprunus.ai.routing.FirstWriteObservation
import org.libprunus.ai.routing.FirstWriteObserver
import org.libprunus.ai.routing.FirstWriteWatch
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class HttpExchangeIntegrationSpec extends Specification {

    def "cancellation firing as the exchange registers stops it before handoff and closes that registration once"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def fireOnRegister = new AtomicBoolean()
        def registrationsClosed = new AtomicInteger()
        def signal = [
            cancelled: { false },
            onCancel: { Runnable action ->
                if (!fireOnRegister.get()) {
                    return ({} as CancellationRegistration)
                }
                action.run()
                return { registrationsClosed.incrementAndGet() } as CancellationRegistration
            }
        ] as CancellationSignal
        def original = data.original(cancellation: signal)
        def ticket = sender.tryReserve(original).orElseThrow()

        when:
        fireOnRegister.set(true)
        def exchange = sender.submit(data.submission(ticket).build())
        def result = await(exchange.completion().toCompletableFuture())
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.StoppedBeforeHandoff
            result.reason() == HandoffStopReason.CANCELLED
            result.exchange() == original.exchange()
            !result.executeEntered()
            result.handoff() instanceof HandoffEvidence.Unproven
            registrationsClosed.get() == 1
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a first-write observation that offers no watch leaves the exchange running and the sender drainable"() {
        given:
        def data = new HttpTransportTestData()
        def offers = new AtomicInteger()
        def sender = data.open(firstWrite: { watched, observer ->
            offers.incrementAndGet()
            Optional.empty()
        } as FirstWriteObservation)
        def original = data.original()
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            offers.get() == 1
            sender.isTerminated()
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a watch attached after the exchange was cancelled is closed at once and stops the exchange before handoff"() {
        given:
        def data = new HttpTransportTestData()
        def cancellation = new TransportCancellation()
        def watchesClosed = new AtomicInteger()
        def sender = data.open(firstWrite: { watched, observer ->
            cancellation.cancel()
            Optional.of({ watchesClosed.incrementAndGet() } as FirstWriteWatch)
        } as FirstWriteObservation)
        def original = data.original(cancellation: cancellation)

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.StoppedBeforeHandoff
            result.reason() == HandoffStopReason.CANCELLED
            !result.executeEntered()
            watchesClosed.get() == 1
            sender.isTerminated()
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "a first-write fact #scenario #effect"() {
        given:
        def data = new HttpTransportTestData()
        def attached = new AtomicReference<FirstWriteObserver>()
        def sender = data.open(firstWrite: { watched, observer ->
            attached.set(observer)
            Optional.of({} as FirstWriteWatch)
        } as FirstWriteObservation)
        def original = data.original()
        def destination = differentDestination
            ? new DestinationBinding(new EndpointId('other-endpoint'), new ReceiverId('local-receiver'),
                new AccountId('local-account'))
            : original.destination()
        def fact = new FirstWriteFact(original.exchange(), destination, data.time.instant().plusSeconds(offsetSeconds))
        data.peer.reply { OutputStream ignored ->
            attached.get().written(fact)
            false
        }

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.executeEntered()
            result.exchange() == original.exchange()
            if (proven) {
                result.handoff() == new HandoffEvidence.Proven(
                    original.exchange(), HandoffBasis.VERIFIED_FIRST_WRITE, fact.observedAt())
            } else {
                result.handoff() instanceof HandoffEvidence.Unproven
            }
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        scenario                          | differentDestination | offsetSeconds || proven
        'at the execute start instant'    | false                | 0             || true
        'for another destination'         | true                 | 0             || false
        'observed before execute started' | false                | -1            || false

        effect = proven ? 'proves the handoff' : 'is ignored and leaves the handoff unproven'
    }

    def "the total deadline ends an in-flight exchange as uncertain; a first write #timing is #effect"() {
        given:
        def data = new HttpTransportTestData()
        def attached = new AtomicReference<FirstWriteObserver>()
        def sender = data.open(firstWrite: { watched, observer ->
            attached.set(observer)
            Optional.of({} as FirstWriteWatch)
        } as FirstWriteObservation)
        def window = ControlledWindow.starting(Duration.ofSeconds(5), data.time::nanoTime as LongSupplier)
        def original = data.original(window: window)
        def ticket = sender.tryReserve(original).orElseThrow()
        def requestSeen = new CountDownLatch(1)
        def deadlinePassed = new CountDownLatch(1)
        def lateWritten = new CountDownLatch(1)
        def fact = new FirstWriteFact(original.exchange(), original.destination(), data.time.instant())
        data.peer.reply { OutputStream ignored ->
            if (proven) {
                attached.get().written(fact)
            }
            requestSeen.countDown()
            await(deadlinePassed, 'deadlinePassed')
            if (!proven) {
                attached.get().written(new FirstWriteFact(original.exchange(), original.destination(),
                    data.time.instant()))
            }
            lateWritten.countDown()
            false
        }

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        def completion = exchange.completion().toCompletableFuture()
        completion.whenComplete { ignored, failure -> requestSeen.countDown() }
        await(requestSeen, 'requestSeen')
        data.time.advance(Duration.ofSeconds(5))
        def result = (TransportExchange.Uncertain) await(completion)
        deadlinePassed.countDown()
        await(lateWritten, 'lateWritten')
        def late = await(result.lateFirstWrite().toCompletableFuture())
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.executeEntered()
            result.exchange() == original.exchange()
            if (proven) {
                result.handoff() == new HandoffEvidence.Proven(
                    original.exchange(), HandoffBasis.VERIFIED_FIRST_WRITE, fact.observedAt())
            } else {
                result.handoff() instanceof HandoffEvidence.Unproven
            }
            result.evidence().problems().contains(ObservationProblem.START_UNPROVEN) == !proven
            late.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        deadlinePassed?.countDown()
        data?.close()

        where:
        timing                    || proven
        'before the deadline'     || true
        'only after the deadline' || false

        effect = proven ? 'the handoff proof' : 'ignored because the total window is closed'
    }

    def "an expired start window that is still open when the timer fires re-arms the deadline"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def start = new AtomicReference<Duration>(Duration.ofSeconds(2))
        def window = CallWindow.following({
            CallWindow.Remaining.builder().total(Duration.ofSeconds(10)).start(start.get()).build()
        } as Supplier<CallWindow.Remaining>)
        def original = data.original(window: window)
        def ticket = sender.tryReserve(original).orElseThrow()
        def requestSeen = new CountDownLatch(1)
        def drop = new CountDownLatch(1)
        data.peer.reply { OutputStream ignored ->
            requestSeen.countDown()
            await(drop, 'drop')
            false
        }

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        def completion = exchange.completion().toCompletableFuture()
        completion.whenComplete { ignored, failure -> requestSeen.countDown() }
        await(requestSeen, 'requestSeen')
        data.time.advance(Duration.ofSeconds(2))
        boolean openAfterFirstTimer = !completion.isDone()
        start.set(Duration.ZERO)
        data.time.advance(Duration.ofSeconds(2))
        def result = await(completion)
        drop.countDown()
        data.closeAndDrain(sender)

        then:
        verifyAll {
            openAfterFirstTimer
            result instanceof TransportExchange.Uncertain
            result.executeEntered()
            result.handoff() instanceof HandoffEvidence.Unproven
            result.evidence().problems().contains(ObservationProblem.START_UNPROVEN)
            data.capacityReturnedOnce()
        }

        cleanup:
        drop?.countDown()
        data?.close()
    }

    def "closing an exchange twice completes it once and returns capacity once"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def original = data.original()
        def ticket = sender.tryReserve(original).orElseThrow()
        def requestSeen = new CountDownLatch(1)
        def drop = new CountDownLatch(1)
        data.peer.reply { OutputStream ignored ->
            requestSeen.countDown()
            await(drop, 'drop')
            false
        }

        when:
        def exchange = sender.submit(data.submission(ticket).build())
        def completion = exchange.completion().toCompletableFuture()
        completion.whenComplete { ignored, failure -> requestSeen.countDown() }
        await(requestSeen, 'requestSeen')
        exchange.close()
        def first = await(completion)
        exchange.close()
        def second = await(exchange.completion().toCompletableFuture())
        drop.countDown()
        data.closeAndDrain(sender)

        then:
        verifyAll {
            first instanceof TransportExchange.Uncertain
            second.is(first)
            data.capacityReturnedOnce()
        }

        cleanup:
        drop?.countDown()
        data?.close()
    }

    def "no watch is offered for an exchange once the tracked watch limit is reached, and it still completes"() {
        given:
        def data = new HttpTransportTestData(HttpTransportTestData.transportBounds().items(1).build())
        def offers = new AtomicInteger()
        def sender = data.open(capacity: SendCapacityPool.create(2), firstWrite: { watched, observer ->
            offers.incrementAndGet()
            Optional.of({} as FirstWriteWatch)
        } as FirstWriteObservation)
        def first = data.original()
        def second = data.original()
        def firstTicket = sender.tryReserve(first).orElseThrow()
        def requestSeen = new CountDownLatch(1)
        def drop = new CountDownLatch(1)
        data.peer.reply { OutputStream ignored ->
            requestSeen.countDown()
            await(drop, 'drop')
            false
        }
        data.peer.reply(response(200))

        when:
        def firstExchange = sender.submit(data.submission(firstTicket).build())
        def firstCompletion = firstExchange.completion().toCompletableFuture()
        firstCompletion.whenComplete { ignored, failure -> requestSeen.countDown() }
        await(requestSeen, 'requestSeen')
        def secondResult = data.send(sender, second)
        int offersAfterSecond = offers.get()
        drop.countDown()
        def firstResult = await(firstCompletion)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            offersAfterSecond == 1
            secondResult instanceof TransportExchange.Received
            secondResult.exchange() == second.exchange()
            firstResult instanceof TransportExchange.Uncertain
            firstResult.exchange() == first.exchange()
            sender.isTerminated()
        }

        cleanup:
        drop?.countDown()
        data?.close()
    }

    def "cancellation raised while the credential is loaned stops the exchange before dispatch and sends nothing"() {
        given:
        def data = new HttpTransportTestData()
        def cancellation = new TransportCancellation()
        def source = Mock(CredentialSource)
        def original = data.original(cancellation: cancellation)

        when:
        def sender = data.open(registration: data.registration(credentials: true), credentials: source)
        data.time.advance(Duration.ofNanos(1))
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        1 * source.useOnce(_, _) >> { request, consumer ->
            cancellation.cancel()
            consumer.use('current-marker'.toCharArray())
            CredentialUseResult.USED
        }
        verifyAll {
            result instanceof TransportExchange.StoppedBeforeHandoff
            result.reason() == HandoffStopReason.CANCELLED
            result.exchange() == original.exchange()
            !result.executeEntered()
            data.peer.requests.isEmpty()
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "an original request that is no longer eligible when its connection decision returns is never written: #scenario"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def deadline = data.time.instant().plusSeconds(10)
        def signalled = new AtomicBoolean()
        def signal = [
            cancelled: { signalled.get() },
            onCancel: { Runnable ignored -> return ({} as CancellationRegistration) }
        ] as CancellationSignal
        def original = data.original(cancellation: signal, notAfter: deadline)
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original, authorization: { observation ->
            if (clockStops) {
                data.time.setUtc(deadline)
            } else {
                signalled.set(true)
            }
            ALLOW
        })
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.exchange() == original.exchange()
            result.executeEntered()
            result.handoff() instanceof HandoffEvidence.Unproven
            data.peer.bytesSeen.get() == 0
            data.heads.isEmpty()
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        scenario                                        || clockStops
        'the absolute deadline passed without a timer'  || true
        'cancellation was signalled without a callback' || false
    }
}
