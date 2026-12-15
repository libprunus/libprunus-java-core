package org.libprunus.ai.client.fixture

import static java.nio.charset.StandardCharsets.UTF_8

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class PeerScriptSpec extends Specification {
    private static final int CONCURRENT_REQUESTS = 64

    private final def executor = Executors.newVirtualThreadPerTaskExecutor()

    def cleanup() {
        executor.shutdown()
        assert executor.awaitTermination(ClientWindow.WAIT.toMillis(), TimeUnit.MILLISECONDS)
    }

    def 'a route queue answers its route before the route-less queue and the route-less queue answers once the route is exhausted'() {
        given:
        def script = new PeerScript()
            .then(PeerReply.json('{"queue":"any"}'))
            .on(PeerRoute.get('/a'), PeerReply.json('{"queue":"route"}'))

        when:
        def first = textOf(script.apply(request('GET', '/a')))
        def second = textOf(script.apply(request('GET', '/a')))
        script.requireNoUnscripted()

        then:
        verifyAll {
            first == '{"queue":"route"}'
            second == '{"queue":"any"}'
        }
    }

    def 'a request with no scripted reply is answered 500 and requireNoUnscripted names its method and path'() {
        given:
        def script = new PeerScript().on(PeerRoute.get('/known'), PeerReply.json('{"queue":"known"}'))

        when:
        def known = script.apply(request('GET', '/known'))
        def missing = script.apply(request('POST', '/missing?x=1'))
        script.requireNoUnscripted()

        then:
        def failure = thrown(AssertionError)
        verifyAll {
            (known as PeerReply.Respond).status() == 200
            (missing as PeerReply.Respond).status() == 500
            failure.message.contains('POST /missing')
            !failure.message.contains('GET /known')
        }
    }

    def 'a request on another method does not take a route reply and a query string is not part of the route'() {
        given:
        def script = new PeerScript().on(PeerRoute.get('/a'), PeerReply.json('{"queue":"route"}'))

        when:
        def wrongMethod = script.apply(request('POST', '/a'))
        def withQuery = script.apply(request('GET', '/a?x=1'))
        script.requireNoUnscripted()

        then:
        def failure = thrown(AssertionError)
        verifyAll {
            (wrongMethod as PeerReply.Respond).status() == 500
            textOf(withQuery) == '{"queue":"route"}'
            failure.message.contains('POST /a')
        }
    }

    def 'concurrent requests each take a different scripted reply and none is delivered twice'() {
        given:
        def expected = (0..<CONCURRENT_REQUESTS).collect { "reply-${it}".toString() }
        def script = new PeerScript()
        expected.each { script.then(PeerReply.json("{\"id\":\"${it}\"}")) }

        when:
        def futures = (0..<CONCURRENT_REQUESTS).collect {
            executor.submit({ textOf(script.apply(request('GET', '/any'))) } as java.util.concurrent.Callable)
        }
        def delivered = futures.collect { it.get(ClientWindow.WAIT.toMillis(), TimeUnit.MILLISECONDS) }
        script.requireNoUnscripted()

        then:
        verifyAll {
            !delivered.isEmpty()
            delivered.size() == expected.size()
            delivered.collect { it.replaceAll(/\{"id":"(.*)"\}/, '$1') }.toSorted() == expected.toSorted()
            delivered.toSet().size() == CONCURRENT_REQUESTS
        }
    }

    private static PeerRequest request(String method, String target) {
        PeerRequest.builder().connection(1).method(method).target(target).headers([:])
            .body(Bytes.copyOf(new byte[0])).build()
    }

    private static String textOf(PeerReply reply) {
        def content = ((reply as PeerReply.Respond).body() as PeerBody.Sized).content()
        new String(content.toArray(), UTF_8)
    }
}
