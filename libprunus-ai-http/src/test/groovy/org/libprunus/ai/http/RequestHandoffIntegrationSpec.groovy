package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpTransportTestData.transportBounds
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.protocol.ConnectionAuthorization.Decision.*
import static org.libprunus.ai.wire.HttpMethod.POST

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.function.LongSupplier
import org.libprunus.ai.client.fixture.LoopbackTls
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.http.fixture.HttpPeer
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.IdlePoolObserver
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.CallPolicy
import org.libprunus.ai.protocol.ConnectionObservation
import org.libprunus.ai.protocol.TransportConfiguration
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.routing.FirstWriteFact
import org.libprunus.ai.routing.FirstWriteObservation
import org.libprunus.ai.routing.FirstWriteObserver
import org.libprunus.ai.routing.FirstWriteWatch
import org.libprunus.ai.wire.Header
import spock.lang.Specification

class RequestHandoffIntegrationSpec extends Specification {

    def "the shipped factory writes the frozen request and trusted trace for one original exchange"() {
        given:
        def data = new HttpTransportTestData()
        def trace = TransportConfiguration.TraceContext.builder(data.bounds)
            .traceparent('00-0123456789abcdef0123456789abcdef-0123456789abcdef-01').tracestate('local=handoff').build()
        def traced = []
        def sender = data.open(trace: { exchange -> traced.add(exchange); Optional.of(trace) })
        def fields = [
            Header.builder().name('X-Client-Tag').value('first').build(),
            Header.builder().name('x-client-tag').value('second').build()
        ]
        def request = data.request('/frozen?q=original%2Bvalue', fields, '{"request":1}', POST)
        def original = data.original(request: request)
        data.peer.reply(response(200, 'Content-Encoding: identity\r\n'))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            result.exchange() == original.exchange()
            result.executeEntered()
            traced == [original.exchange()]
            data.peer.requests*.start() == ['POST /frozen?q=original%2Bvalue HTTP/1.1']
            def wire = data.peer.requests.first()
            def tags = wire.values('X-Client-Tag')
            tags.size() == 2
            tags == ['first', 'second']
            def encodings = wire.values('Accept-Encoding')
            encodings.size() == 1
            encodings == ['identity']
            def parents = wire.values('traceparent')
            parents.size() == 1
            parents == [trace.traceparent()]
            def states = wire.values('tracestate')
            states.size() == 1
            states == [trace.tracestate().orElseThrow()]
            wire.values('Authorization').isEmpty()
            new String(wire.body(), UTF_8) == '{"request":1}'
            fields.size() == 2
            request.headers().size() == fields.size()
            request.headers() == fields
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "wire headers preserve their order through bearer authentication with policy #registration"() {
        given:
        def data = new HttpTransportTestData()
        def trace = TransportConfiguration.TraceContext.builder(data.bounds)
            .traceparent('00-0123456789abcdef0123456789abcdef-0123456789abcdef-01').tracestate('local=handoff').build()
        def fixed = Header.builder(data.bounds).name('X-Client-Tag').value('fixed').build()
        def frozen = Header.builder(data.bounds).name(WireField.TAG.headerName()).value('frozen').build()
        def policy = registration == PolicyRegistration.INSTALLED ? new WirePolicy(data.bounds, fixed) : null
        def credentials = data.publication('v'.repeat(16).toCharArray())
        def sender = data.open(registration: data.registration(credentials: true), credentials: credentials,
            trace: { ignored -> Optional.of(trace) }, callPolicy: policy)
        def request = data.request('/policy-order', [frozen], '{"request":1}', POST)
        def original = data.original(request: request, callPolicy: policy, callValues: 'offered')
        def relevantNames = [frozen.name(), 'Accept-Encoding', 'traceparent', 'tracestate', fixed.name(), 'Authorization']
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            data.peer.requests*.start() == ['POST /policy-order HTTP/1.1']
            def wire = data.peer.requests.first()
            def wireNames = wire.fields().collect { it.substring(0, it.indexOf(':')) }.findAll { it in relevantNames }
            def wireTags = wire.values(frozen.name())
            def wireFixed = wire.values(fixed.name())
            names.size() == nameCount
            tags.size() == tagCount
            fixedTags.size() == fixedCount
            wireFixed.size() == fixedTags.size()
            fixedCount > 0 || fixedTags.empty
            fixedCount > 0 || wireFixed.empty
            wireFixed == fixedTags
            wireNames.size() == names.size()
            wireNames == names
            wireTags.size() == tags.size()
            wireTags == tags
            def encodings = wire.values('Accept-Encoding')
            encodings.size() == 1
            encodings == ['identity']
            def parents = wire.values('traceparent')
            parents.size() == 1
            parents == [trace.traceparent()]
            def states = wire.values('tracestate')
            states.size() == 1
            states == [trace.tracestate().orElseThrow()]
            wire.values('Authorization').size() == 1
            data.borrowCount.get() == 1
            request.headers().size() == 1
            request.headers() == [frozen]
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        registration                 || nameCount | tagCount | fixedCount | names                                                                                                                                    | tags                  | fixedTags
        PolicyRegistration.ABSENT    || 5         | 1        | 0          | ['X-Attempt-Tag', 'Accept-Encoding', 'traceparent', 'tracestate', 'Authorization']                                                         | ['frozen']            | []
        PolicyRegistration.INSTALLED || 7         | 2        | 1          | ['X-Attempt-Tag', 'Accept-Encoding', 'traceparent', 'tracestate', 'X-Client-Tag', 'X-Attempt-Tag', 'Authorization']                          | ['frozen', 'offered'] | ['fixed']
    }

    private enum PolicyRegistration { ABSENT, INSTALLED }

    private enum WireField implements CallPolicy.Field {
        TAG

        String headerName() { 'X-Attempt-Tag' }
        CallPolicy.Presence presence() { CallPolicy.Presence.REQUIRED }
    }

    private static final class WirePolicy extends CallPolicy<String, WireField> {
        WirePolicy(ConstructionBounds bounds, Header fixed) {
            super(WireField, bounds, fixed)
        }

        @Override
        protected void write(String value, CallPolicy.Sink<WireField> sink) {
            sink.put(WireField.TAG, value)
        }
    }

    def "endpoint TLS trust allows an HTTP request only when #scenario"() {
        given:
        def identity = InetAddress.ofLiteral(certificateAddress)
        def tls = LoopbackTls.forAddress(identity)
        def peer = HttpPeer.tls(tls.serverContext())
        def data = new HttpTransportTestData(transportBounds().build(), peer)
        def trust = trusted ? tls.trust() : LoopbackTls.forAddress(identity).trust()
        def sender = data.open(tlsTrust: trust)
        def original = data.original(request: data.request('/tls-origin'))
        peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        closeWithinBudget(sender)
        peer.drain()

        then:
        verifyAll {
            result.exchange() == original.exchange()
            result.executeEntered()
            peer.tlsAttempts.get() == 1
            if (accepted) {
                result instanceof TransportExchange.Received
                peer.requests*.start() == ['GET /tls-origin HTTP/1.1']
                data.heads*.status() == [200]
            } else {
                result instanceof TransportExchange.Uncertain
                result.handoff() instanceof HandoffEvidence.Unproven
                peer.bytesSeen.get() == 0
                peer.requests.isEmpty()
                data.heads.isEmpty()
            }
            data.capacityReturnedOnce()
        }

        cleanup:
        if (data != null) {
            data.close()
        } else {
            peer?.close()
        }

        where:
        scenario                          | certificateAddress | trusted || accepted
        'the trust and IP identity match' | '127.0.0.1'        | true    || true
        'the certificate is untrusted'    | '127.0.0.1'        | false   || false
        'the IP identity differs'         | '127.0.0.2'        | true    || false
    }

    def "connection decision #scenario applies to the selected direct socket before original request bytes"() {
        given:
        def data = new HttpTransportTestData()
        def watches = new CopyOnWriteArrayList<>()
        def sender = data.open(firstWrite: { exchange, observer ->
            watches.add(exchange)
            Optional.of({} as FirstWriteWatch)
        } as FirstWriteObservation)
        def original = data.original()
        def observations = new CopyOnWriteArrayList<ConnectionObservation>()
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original, authorization: { observation ->
            observations.add(observation)
            if (decisionThrows) {
                throw new IllegalStateException('probe')
            }
            decision
        })
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            result.executeEntered()
            result.exchange() == original.exchange()
            observations.size() == 1
            def observed = observations.first()
            observed.exchange() == original.exchange()
            observed.destination() == original.destination()
            observed.resolution().peer() == new InetSocketAddress(data.peer.LOOPBACK, data.peer.port())
            observed.resolution().resolvedAddress() == Optional.of(data.peer.LOOPBACK)
            observed.resolution().proxyTarget().isEmpty()
            watches == [original.exchange()]
            result.class == resultType
            data.peer.requests.size() == requestCount
            if (requestCount == 0) {
                result.reason() == HandoffStopReason.AUTHORITY
                result.handoff() instanceof HandoffEvidence.Unproven
                data.peer.bytesSeen.get() == 0
            } else {
                data.peer.requests*.start() == ["GET ${original.request().path()} HTTP/1.1".toString()]
            }
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        scenario      | decision    | decisionThrows || resultType                             | requestCount
        'allow'       | ALLOW       | false          || TransportExchange.Received             | 1
        'deny'        | DENY        | false          || TransportExchange.StoppedBeforeHandoff | 0
        'unavailable' | UNAVAILABLE | false          || TransportExchange.StoppedBeforeHandoff | 0
        'null'        | null        | false          || TransportExchange.StoppedBeforeHandoff | 0
        'throw'       | null        | true           || TransportExchange.StoppedBeforeHandoff | 0
    }

    def "a forward proxy observes the registered authority while the callback sees the actual proxy socket"() {
        given:
        def data = new HttpTransportTestData()
        def target = new HttpPeer()
        def origin = target.origin()
        def peerAddress = new InetSocketAddress(data.peer.LOOPBACK, data.peer.port())
        def registration = data.registration(origin: origin, proxy: peerAddress)
        def sender = data.open(registration: registration)
        def original = data.original()
        def selected = new AtomicReference<ConnectionObservation>()
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original, authorization: { observation ->
            selected.set(observation)
            ALLOW
        })

        closeWithinBudget(sender)
        data.peer.drain()
        target.drain()

        then:
        verifyAll {
            result instanceof TransportExchange.Received
            selected.get().exchange() == original.exchange()
            selected.get().resolution().peer() == peerAddress
            selected.get().resolution().proxyTarget().orElseThrow().port == origin.port
            data.peer.requests*.start() == ["GET ${origin}${original.request().path()} HTTP/1.1".toString()]
            def hosts = data.peer.requests.first().values('Host')
            hosts.size() == 1
            hosts == [origin.authority]
            target.bytesSeen.get() == 0
        }

        cleanup:
        try {
            data?.close()
        } finally {
            target?.close()
        }
    }

    def "a reused direct connection supplies the live socket address for the new original exchange"() {
        given:
        def data = new HttpTransportTestData()
        def pool = new IdlePoolObserver(data.peer.origin())
        def sender = data.open()
        def observations = new CopyOnWriteArrayList<ConnectionObservation>()
        def first = data.original()
        def second = data.original()
        data.peer.reply(response(200, '', '{}', true))
        data.peer.reply(response(200))

        def authorize = { observation ->
            observations.add(observation)
            ALLOW
        }

        when:
        def firstResult = data.send(sender, first, authorization: authorize)
        def releasedEndpoint = pool.awaitIdle()
        assert observations.size() == 1
        def releasedExchange = observations.first().exchange()
        def secondResult = data.send(sender, second, authorization: authorize)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            firstResult instanceof TransportExchange.Received
            !releasedEndpoint.blank
            releasedExchange == firstResult.exchange()
            secondResult instanceof TransportExchange.Received
            observations*.exchange() == [first.exchange(), second.exchange()]
            observations[1].connection().is(observations[0].connection())
            observations*.resolution()*.peer() == [new InetSocketAddress(data.peer.LOOPBACK, data.peer.port())] * 2
            observations*.resolution()*.resolvedAddress() == [Optional.of(data.peer.LOOPBACK)] * 2
            data.peer.requests*.connectionNumber() == [1, 1]
            data.peer.requests*.start() == [first, second].collect { "GET ${it.request().path()} HTTP/1.1".toString() }
        }

        cleanup:
        try {
            pool?.close()
        } finally {
            data?.close()
        }
    }

    def "a refused CONNECT sends no original request, authorization, or trace to the proxy"() {
        given:
        def data = new HttpTransportTestData()
        def target = new HttpPeer()
        def origin = URI.create("https://${target.origin().authority}")
        def registration = data.registration(origin: origin,
            proxy: new InetSocketAddress(data.peer.LOOPBACK, data.peer.port()))
        def trace = TransportConfiguration.TraceContext.builder(data.bounds)
            .traceparent('00-0123456789abcdef0123456789abcdef-0123456789abcdef-01').build()
        def sender = data.open(registration: registration, trace: { ignored -> Optional.of(trace) })
        def original = data.original()
        def observed = []
        data.peer.reply(response(403, '', ''))

        when:
        def result = data.send(sender, original, authorization: { observation ->
            observed.add(observation)
            ALLOW
        })
        closeWithinBudget(sender)
        data.peer.drain()
        target.drain()

        then:
        verifyAll {
            result.exchange() == original.exchange()
            result.executeEntered()
            result.handoff() instanceof HandoffEvidence.Unproven
            observed.isEmpty()
            data.peer.requests*.start() == ["CONNECT ${origin.authority} HTTP/1.1".toString()]
            data.peer.requests.first().values('traceparent').isEmpty()
            data.peer.requests.first().values('Authorization').isEmpty()
            target.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        try {
            data?.close()
        } finally {
            target?.close()
        }
    }

    def "#proof first-write evidence remains distinct from response loss"() {
        given:
        def data = new HttpTransportTestData()
        def attached = new AtomicReference<FirstWriteObserver>()
        def sender = data.open(firstWrite: { exchange, observer ->
            attached.set(observer)
            Optional.of({} as FirstWriteWatch)
        } as FirstWriteObservation)
        def original = data.original()
        def factExchange = matches ? original.exchange() : new ExchangeId('different-exchange')
        def fact = new FirstWriteFact(factExchange, original.destination(), data.time.instant())
        data.peer.reply { OutputStream ignored ->
            attached.get().written(fact)
            false
        }

        when:
        def result = data.send(sender, original)
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            result instanceof TransportExchange.Uncertain
            result.executeEntered()
            result.exchange() == original.exchange()
            if (matches) {
                result.handoff() == new HandoffEvidence.Proven(
                    original.exchange(), HandoffBasis.VERIFIED_FIRST_WRITE, fact.observedAt())
            } else {
                result.handoff() instanceof HandoffEvidence.Unproven
            }
            data.peer.requests*.start() == ["GET ${original.request().path()} HTTP/1.1".toString()]
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        proof      || matches
        'Matching' || true
        'Wrong'    || false
    }

    def "an uncertain exchange delivers #expected exactly once through the late first-write stage"() {
        given:
        def data = new HttpTransportTestData()
        def attached = new AtomicReference<FirstWriteObserver>()
        def closedWatches = new AtomicInteger()
        def requestSeen = new CountDownLatch(1)
        def drop = new CountDownLatch(1)
        def sender = data.open(firstWrite: { ignored, observer ->
            attached.set(observer)
            Optional.of({ closedWatches.incrementAndGet() } as FirstWriteWatch)
        } as FirstWriteObservation)
        def deadline = data.time.instant().plusSeconds(1)
        def window = ControlledWindow.starting(Duration.ofSeconds(5), data.time::nanoTime as LongSupplier)
        def original = data.original(window: window, notAfter: deadline)
        def ticket = sender.tryReserve(original).orElseThrow()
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
        data.time.advance(Duration.ofSeconds(1))
        def result = (TransportExchange.Uncertain) await(completion)
        def observations = new CopyOnWriteArrayList<Optional<FirstWriteFact>>()
        def observed = result.lateFirstWrite().thenAccept { observations.add(it) }.toCompletableFuture()
        int closedAtStartDeadline = closedWatches.get()
        boolean beforeProof = !observed.isDone()
        data.time.advance(Duration.ofSeconds(1))
        def late = new FirstWriteFact(original.exchange(), original.destination(), data.time.instant())
        attached.get().written(new FirstWriteFact(new ExchangeId('another-late-exchange'), late.destination(), late.observedAt()))
        boolean ignoredWrongExchange = !observed.isDone()
        if (confirmed) {
            attached.get().written(late)
            attached.get().written(new FirstWriteFact(late.exchange(), late.destination(), late.observedAt().plusNanos(1)))
        }
        boolean resolvedBeforeWatchClosed = observed.isDone()
        data.time.advance(Duration.ofSeconds(3))
        await(observed)
        attached.get().written(late)
        def observedAgain = await(exchange.completion().toCompletableFuture())
        def lateAgain = await(result.lateFirstWrite().toCompletableFuture())
        drop.countDown()
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            result.executeEntered()
            result.handoff() instanceof HandoffEvidence.Unproven
            result.exchange() == original.exchange()
            result.notAfter() == Optional.of(deadline)
            observedAgain.is(result)
            beforeProof
            ignoredWrongExchange
            resolvedBeforeWatchClosed == confirmed
            observations.size() == 1
            lateAgain == observations.first()
            lateAgain.stream().count() == (confirmed ? 1L : 0L)
            if (confirmed) {
                lateAgain.orElseThrow().is(late)
                lateAgain.orElseThrow().observedAt() == deadline.plusSeconds(1)
            }
            closedAtStartDeadline == 0
            closedWatches.get() == 1
            sender.tryReserve(original).isEmpty()
            data.peer.requests.size() == 1
            data.capacityReturnedOnce()
        }

        cleanup:
        drop?.countDown()
        data?.close()

        where:
        expected                         || confirmed
        'the original verified late fact' || true
        'absence on watch closure'       || false
    }

    def "#stop fences a connection decision suspended after execute"() {
        given:
        def data = new HttpTransportTestData()
        def sender = data.open()
        def entered = new CompletableFuture<Void>()
        def release = new CountDownLatch(1)
        def deadline = data.time.instant().plusSeconds(1)
        def original = data.original(notAfter: deadline)
        def ticket = sender.tryReserve(original).orElseThrow()
        def submission = data.submission(ticket, authorization: { ignored ->
            entered.complete(null)
            await(release, 'release')
            ALLOW
        }).build()

        when:
        def exchange = sender.submit(submission)
        def completion = exchange.completion().toCompletableFuture()
        await(CompletableFuture.anyOf(entered, completion))
        if (cancel) {
            closeWithinBudget(exchange)
        } else {
            data.time.advance(Duration.ofSeconds(1))
        }
        release.countDown()
        def result = await(completion)
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            entered.isDone()
            result.exchange() == original.exchange()
            result.executeEntered()
            result.notAfter() == Optional.of(deadline)
            result.handoff() instanceof HandoffEvidence.Unproven
            result instanceof TransportExchange.Uncertain
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        release?.countDown()
        data?.close()

        where:
        stop                    || cancel
        'The original deadline' || false
        'Cancellation'          || true
    }
}
