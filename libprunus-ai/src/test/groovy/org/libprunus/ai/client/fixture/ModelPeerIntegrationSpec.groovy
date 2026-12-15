package org.libprunus.ai.client.fixture

import static java.nio.charset.StandardCharsets.UTF_8

import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.Function
import javax.net.ssl.SSLException
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ModelPeerIntegrationSpec extends Specification {
    private static final String ORIGIN_HOST = 'api.example.test'
    private static final String SCENARIO_HEADER = 'X-Scenario'
    private static final String REFUSED_KEYWORD = 'refuse-me'
    private static final String FIRST_PIECE = 'first-piece;'
    private static final String SECOND_PIECE = 'second-piece;'

    enum Finish {
        ENDED(ClientWindow.WAIT),
        FAILED(ClientWindow.WAIT),
        OPEN(ClientWindow.NEGATIVE_WAIT),
        NO_RESPONSE(ClientWindow.WAIT)

        final Duration budget

        Finish(Duration budget) {
            this.budget = budget
        }
    }

    enum Scenario {
        OVERLOAD('overload', 'hello', 503, '{"reply":"overload"}'),
        REFUSED('plain', REFUSED_KEYWORD + ' now', 409, '{"reply":"refused"}'),
        COMPLETED('plain', 'hello', 200, '{"reply":"completed"}')

        final String headerValue
        final String body
        final int status
        final String replyBody

        Scenario(String headerValue, String body, int status, String replyBody) {
            this.headerValue = headerValue
            this.body = body
            this.status = status
            this.replyBody = replyBody
        }

        PeerReply reply() {
            PeerReply.status(status, replyBody)
        }
    }

    enum Persistence {
        KEEP_OPEN, CLOSE_AFTER_REPLY
    }

    enum Shape {
        SIZED, STREAMED, INTERRUPTED, HELD, TRUNCATED, DROPPED
    }

    private final ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()
    private final HttpClient plainClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(ClientWindow.WAIT).build()
    private final List<AutoCloseable> peers = []
    private final List<HttpClient> clients = [plainClient]

    def cleanup() {
        def failures = []
        peers.reverse().each {
            try {
                it.close()
            } catch (Throwable failure) {
                failures << failure
            }
        }
        clients.each { it.shutdownNow() }
        readers.shutdown()
        if (!readers.awaitTermination(ClientWindow.WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
            failures << new AssertionError('The reader tasks did not end within the wait budget')
        }
        if (!failures.isEmpty()) {
            def first = failures.first()
            failures.drop(1).each { first.addSuppressed(it) }
            throw first
        }
    }

    def 'a request header, a body keyword or neither selects its own reply and the peer records the exact request'() {
        given:
        def peer = track(ModelPeer.onLoopback({ PeerRequest request ->
            request.values(SCENARIO_HEADER).contains(Scenario.OVERLOAD.headerValue) ? Scenario.OVERLOAD.reply()
                : request.bodyText().contains(REFUSED_KEYWORD) ? Scenario.REFUSED.reply()
                : Scenario.COMPLETED.reply()
        } as Function))
        def request = HttpRequest.newBuilder(peer.origin().resolve('/v1/things?limit=2'))
            .header(SCENARIO_HEADER, scenario.headerValue).header('Content-Type', 'text/plain')
            .POST(HttpRequest.BodyPublishers.ofString(scenario.body)).timeout(ClientWindow.WAIT).build()

        when:
        def response = plainClient.send(request, HttpResponse.BodyHandlers.ofString())

        then:
        def recorded = peer.requests()
        verifyAll {
            response.statusCode() == scenario.status
            response.body() == scenario.replyBody
            recorded.size() == 1
            recorded[0].method() == 'POST'
            recorded[0].target() == '/v1/things?limit=2'
            recorded[0].path() == '/v1/things'
            recorded[0].values('x-scenario') == [scenario.headerValue]
            recorded[0].values('content-type') == ['text/plain']
            recorded[0].bodyText() == scenario.body
            recorded[0].connection() == 1
            peer.connectionCount() == 1
        }

        where:
        scenario << Scenario.values().toList()
    }

    def 'a request is already recorded while its responder is still blocked'() {
        given:
        def entered = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def peer = track(ModelPeer.onLoopback({ PeerRequest request ->
            entered.countDown()
            assert release.await(ClientWindow.WAIT.toMillis(), TimeUnit.MILLISECONDS)
            PeerReply.json('{"reply":"late"}')
        } as Function))
        def pending = plainClient.sendAsync(HttpRequest.newBuilder(peer.origin().resolve('/v1/slow')).timeout(ClientWindow.WAIT).build(),
            HttpResponse.BodyHandlers.ofString())

        when:
        assert entered.await(ClientWindow.WAIT.toMillis(), TimeUnit.MILLISECONDS)
        def recordedWhileBlocked = peer.requests()
        def doneWhileBlocked = pending.isDone()
        release.countDown()
        def response = pending.get(ClientWindow.WAIT.toMillis(), TimeUnit.MILLISECONDS)

        then:
        verifyAll {
            recordedWhileBlocked*.path() == ['/v1/slow']
            !doneWhileBlocked
            response.statusCode() == 200
            response.body() == '{"reply":"late"}'
        }
    }

    def 'each delivery shape reaches the client as its framing says'() {
        given:
        def peer = track(ModelPeer.onLoopback({ PeerRequest request -> replyFor(shape) } as Function))

        when:
        def outcome = exchangeOf(peer, expectedFinish, expectedText)

        then:
        verifyAll {
            outcome.finish == expectedFinish
            outcome.status == expectedStatus
            outcome.transferEncoding == expectedTransferEncoding
            outcome.text == expectedText
            peer.requests().size() == 1
        }

        where:
        shape              || expectedFinish       | expectedStatus | expectedTransferEncoding | expectedText
        Shape.SIZED        || Finish.ENDED         | 200            | null                     | 'sized-content'
        Shape.STREAMED     || Finish.ENDED         | 200            | 'chunked'                | FIRST_PIECE + SECOND_PIECE
        Shape.INTERRUPTED  || Finish.FAILED        | 200            | 'chunked'                | FIRST_PIECE
        Shape.HELD         || Finish.OPEN          | 200            | 'chunked'                | FIRST_PIECE
        Shape.TRUNCATED    || Finish.FAILED        | 200            | null                     | 'truncated-content'
        Shape.DROPPED      || Finish.NO_RESPONSE   | null           | null                     | ''
    }

    def 'a gated body delivers the part before the gate, withholds the rest while closed and releases it on open'() {
        given:
        def gate = new PeerGate()
        def peer = track(ModelPeer.onLoopback({ PeerRequest request ->
            PeerReply.gated(gate).mediaType('text/plain').before([bytes(FIRST_PIECE)]).after([bytes(SECOND_PIECE)]).build()
        } as Function))
        def response = plainClient.send(HttpRequest.newBuilder(peer.origin().resolve('/v1/held')).timeout(ClientWindow.WAIT).build(),
            HttpResponse.BodyHandlers.ofInputStream())
        def probe = new StreamProbe(response.body())
        readers.submit(probe)

        when:
        gate.awaitReached()
        def stateWhileClosed = gate.state()
        def beforeArrived = probe.awaitText(FIRST_PIECE, ClientWindow.WAIT)
        def afterArrivedWhileClosed = probe.awaitText(SECOND_PIECE, ClientWindow.NEGATIVE_WAIT)
        gate.open()
        def afterArrivedWhenOpen = probe.awaitText(SECOND_PIECE, ClientWindow.WAIT)
        def finish = probe.awaitFinish(ClientWindow.WAIT)

        then:
        verifyAll {
            stateWhileClosed == PeerGate.State.REACHED
            beforeArrived
            !afterArrivedWhileClosed
            afterArrivedWhenOpen
            finish == Finish.ENDED
            gate.state() == PeerGate.State.OPEN
        }
    }

    def 'a proxied peer answers an https request tunnelled to the origin authority'() {
        given:
        def peer = track(ModelPeer.proxying(URI.create("https://${ORIGIN_HOST}"),
            { PeerRequest request -> PeerReply.json('{"reply":"tunnelled"}') } as Function))
        def client = track(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .proxy(ProxySelector.of(peer.proxyTarget().address())).sslContext(peer.tlsContext())
            .connectTimeout(ClientWindow.WAIT).build())

        when:
        def response = client.send(HttpRequest.newBuilder(URI.create("https://${ORIGIN_HOST}/v1/models")).timeout(ClientWindow.WAIT).build(),
            HttpResponse.BodyHandlers.ofString())

        then:
        def recorded = peer.requests()
        verifyAll {
            response.statusCode() == 200
            response.body() == '{"reply":"tunnelled"}'
            recorded*.path() == ['/v1/models']
            recorded[0].values('Host') == [ORIGIN_HOST]
            peer.connectionCount() == 1
        }
    }

    def 'a plain loopback peer answers on the literal loopback address'() {
        given:
        def peer = track(ModelPeer.onLoopback({ PeerRequest request -> PeerReply.json('{"reply":"plain"}') } as Function))

        when:
        def response = plainClient.send(HttpRequest.newBuilder(peer.origin().resolve('/v1/ping')).timeout(ClientWindow.WAIT).build(),
            HttpResponse.BodyHandlers.ofString())

        then:
        verifyAll {
            peer.origin().scheme == 'http'
            peer.origin().host == '127.0.0.1'
            response.statusCode() == 200
            response.body() == '{"reply":"plain"}'
            peer.requests()*.path() == ['/v1/ping']
        }
    }

    def 'a tls loopback peer is reached through its own context and refused by a context that trusts another peer'() {
        given:
        def peer = track(ModelPeer.onLoopbackWithTls(ModelPeer.LOOPBACK_ADDRESS,
            { PeerRequest request -> PeerReply.json('{"reply":"secure"}') } as Function))
        def other = track(ModelPeer.onLoopbackWithTls(ModelPeer.LOOPBACK_ADDRESS,
            { PeerRequest request -> PeerReply.json('{"reply":"other"}') } as Function))
        def trusting = track(HttpClient.newBuilder().sslContext(peer.tlsContext()).connectTimeout(ClientWindow.WAIT).build())
        def mistrusting = track(HttpClient.newBuilder().sslContext(other.tlsContext()).connectTimeout(ClientWindow.WAIT).build())
        def request = HttpRequest.newBuilder(peer.origin().resolve('/v1/ping')).timeout(ClientWindow.WAIT).build()

        when:
        def response = trusting.send(request, HttpResponse.BodyHandlers.ofString())
        def refusal = null
        try {
            mistrusting.send(request, HttpResponse.BodyHandlers.ofString())
        } catch (IOException failure) {
            refusal = failure
        }

        then:
        verifyAll {
            peer.origin().scheme == 'https'
            response.statusCode() == 200
            response.body() == '{"reply":"secure"}'
            refusal instanceof SSLException
            peer.requests()*.path() == ['/v1/ping']
        }
    }

    def 'two requests share a connection number only when the reply keeps the connection open'() {
        given:
        def peer = track(ModelPeer.onLoopback({ PeerRequest request ->
            replyFor(persistence)
        } as Function))
        def request = HttpRequest.newBuilder(peer.origin().resolve('/v1/again')).timeout(ClientWindow.WAIT).build()

        when:
        plainClient.send(request, HttpResponse.BodyHandlers.ofString())
        plainClient.send(request, HttpResponse.BodyHandlers.ofString())

        then:
        verifyAll {
            peer.requests()*.connection() == expectedConnections
            peer.connectionCount() == expectedConnections.max()
        }

        where:
        persistence                  || expectedConnections
        Persistence.KEEP_OPEN        || [1, 1]
        Persistence.CLOSE_AFTER_REPLY || [1, 2]
    }

    def 'closing a peer with a parked exchange returns, opens the gate and ends the client exchange'() {
        given:
        def gate = new PeerGate()
        def peer = track(ModelPeer.onLoopback({ PeerRequest request ->
            PeerReply.gated(gate).mediaType('text/plain').before([bytes(FIRST_PIECE)]).after([bytes(SECOND_PIECE)]).build()
        } as Function))
        def response = plainClient.send(HttpRequest.newBuilder(peer.origin().resolve('/v1/held')).timeout(ClientWindow.WAIT).build(),
            HttpResponse.BodyHandlers.ofInputStream())
        def probe = new StreamProbe(response.body())
        readers.submit(probe)
        gate.awaitReached()

        when:
        peer.close()
        def finish = probe.awaitFinish(ClientWindow.WAIT)

        then:
        verifyAll {
            finish == Finish.FAILED
            gate.state() == PeerGate.State.OPEN
            peer.requests()*.path() == ['/v1/held']
        }
    }

    def 'a responder that throws is answered 500 and fails the spec at close naming the failure'() {
        given:
        def peer = track(ModelPeer.onLoopback({ PeerRequest request -> throw new IllegalStateException('responder-exploded') } as Function))

        when:
        def response = plainClient.send(HttpRequest.newBuilder(peer.origin().resolve('/v1/boom')).timeout(ClientWindow.WAIT).build(),
            HttpResponse.BodyHandlers.ofString())
        def recordedBeforeClose = peer.requests()*.path()
        peer.close()

        then:
        def failure = thrown(AssertionError)
        verifyAll {
            response.statusCode() == 500
            recordedBeforeClose == ['/v1/boom']
            failure.message.contains('responder-exploded')
        }
    }

    private <T extends AutoCloseable> T track(T resource) {
        peers << resource
        resource
    }

    private HttpClient track(HttpClient client) {
        clients << client
        client
    }

    private static Bytes bytes(String text) {
        Bytes.copyOf(text.getBytes(UTF_8))
    }

    private static PeerReply replyFor(Persistence persistence) {
        switch (persistence) {
            case Persistence.KEEP_OPEN: return PeerReply.keepingConnection(200, [:], new PeerBody.Sized(bytes('kept')))
            case Persistence.CLOSE_AFTER_REPLY: return PeerReply.json('{"reply":"closed"}')
        }
    }

    private static PeerReply replyFor(Shape shape) {
        switch (shape) {
            case Shape.SIZED: return PeerReply.sized(200, ['Content-Type': ['text/plain']], bytes('sized-content'))
            case Shape.STREAMED: return PeerReply.chunks('text/plain', [bytes(FIRST_PIECE), bytes(SECOND_PIECE)])
            case Shape.INTERRUPTED: return PeerReply.interrupted('text/plain', [bytes(FIRST_PIECE)])
            case Shape.HELD: return PeerReply.held('text/plain', [bytes(FIRST_PIECE)])
            case Shape.TRUNCATED: return PeerReply.truncated('text/plain', bytes('truncated-content'))
            case Shape.DROPPED: return PeerReply.drop()
        }
    }

    private Map exchangeOf(ModelPeer peer, Finish expectedFinish, String expectedText) {
        def request = HttpRequest.newBuilder(peer.origin().resolve('/v1/shape'))
            .POST(HttpRequest.BodyPublishers.ofString('shape')).timeout(ClientWindow.WAIT).build()
        HttpResponse<InputStream> response
        try {
            response = plainClient.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
                .get(ClientWindow.WAIT.toMillis(), TimeUnit.MILLISECONDS)
        } catch (ExecutionException ignored) {
            return [finish: Finish.NO_RESPONSE, status: null, transferEncoding: null, text: '']
        }
        def probe = new StreamProbe(response.body())
        readers.submit(probe)
        probe.awaitText(expectedText, ClientWindow.WAIT)
        def finish = probe.awaitFinish(expectedFinish.budget)
        [finish: finish, status: response.statusCode(), transferEncoding: response.headers().firstValue('transfer-encoding').orElse(null),
         text: probe.snapshot()]
    }

    private static final class StreamProbe implements Runnable {
        private final InputStream stream
        private final StringBuilder text = new StringBuilder()
        private Finish finish = Finish.OPEN

        StreamProbe(InputStream stream) {
            this.stream = stream
        }

        @Override
        void run() {
            def buffer = new byte[256]
            try {
                int count
                while ((count = stream.read(buffer)) != -1) {
                    append(new String(buffer, 0, count, UTF_8))
                }
                conclude(Finish.ENDED)
            } catch (IOException | RuntimeException ignored) {
                conclude(Finish.FAILED)
            }
        }

        synchronized String snapshot() {
            text.toString()
        }

        synchronized boolean awaitText(String needle, Duration budget) {
            def deadline = System.nanoTime() + budget.toNanos()
            while (!text.toString().contains(needle) && finish == Finish.OPEN) {
                def remaining = deadline - System.nanoTime()
                if (remaining <= 0) {
                    return false
                }
                TimeUnit.NANOSECONDS.timedWait(this, remaining)
            }
            text.toString().contains(needle)
        }

        synchronized Finish awaitFinish(Duration budget) {
            def deadline = System.nanoTime() + budget.toNanos()
            while (finish == Finish.OPEN) {
                def remaining = deadline - System.nanoTime()
                if (remaining <= 0) {
                    break
                }
                TimeUnit.NANOSECONDS.timedWait(this, remaining)
            }
            finish
        }

        private synchronized void append(String piece) {
            text.append(piece)
            notifyAll()
        }

        private synchronized void conclude(Finish outcome) {
            finish = outcome
            notifyAll()
        }
    }
}
