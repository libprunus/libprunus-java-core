package org.libprunus.ai.wire

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withHeaderFieldBytes
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList
import static org.libprunus.ai.wire.fixture.WireTestData.boundedFrozenRequest
import static org.libprunus.ai.wire.fixture.WireTestData.bytes
import static org.libprunus.ai.wire.fixture.WireTestData.frozenRequest
import static org.libprunus.ai.wire.fixture.WireTestData.header

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class FrozenRequestSpec extends Specification {

    private static final int TARGET_LIMIT = 8_192
    private static final int HEADER_COUNT_LIMIT = 1_024
    private static final int HEADER_BLOCK_LIMIT = 32_768

    def "freeze preserves origin target spelling grouped header names values and order and all body bytes"() {
        given:
        def path = '/v1/items/%2f/%2F?q=%2b+%20&tag=x&tag=y?tail'
        def headers = [header('X-Repeat', 'a  b\tc'), header('x-repeat', ''), header('Content-Type', 'application/json')]
        byte[] content = [0, 49, 10, -1]
        def body = Bytes.copyOf(content)

        when:
        def request = frozenRequest(path: path, headers: headers, body: body)
        headers.reverse(true)
        content[1] = 0

        then:
        verifyAll {
            request.method() == HttpMethod.POST
            request.path() == path
            request.headers().collect { [it.name(), it.value()] } ==
                    [['X-Repeat', 'a  b\tc'], ['x-repeat', ''], ['Content-Type', 'application/json']]
            request.body().toArray().toList() == ([0, 49, 10, -1] as byte[]).toList()
        }
    }

    def "repeated headers preserve grouping when a different field comes #placement"() {
        given:
        def body = bytes('')

        when:
        def result = freeze('/', headers, body)

        then:
        result.failure?.message == message
        result.value?.headers()*.name() == names

        where:
        placement | headers || names                            | message
        'after'   | [header('X-Group', 'one'), header('x-gRoUp', 'two'), header('X-Later', 'z')] || ['X-Group', 'x-gRoUp', 'X-Later'] | null
        'between' | [header('X-Group', 'one'), header('X-Later', 'z'), header('x-gRoUp', 'two')] || null                             | 'Repeated header is interleaved'
    }

    def "freeze refuses invalid origin-form target #description"() {
        given:
        def body = Bytes.copyOf(new byte[0])

        when:
        frozenRequest(path: target, body: body)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        description    | target || message
        'absolute URL' | 'https://example.invalid/items' || 'Invalid request path'
        'network path' | '//example.invalid/items' || 'Invalid request path'
        'authority'    | 'example.invalid:80' || 'Invalid request path'
        'relative'     | 'items' || 'Invalid request path'
        'asterisk'     | '*' || 'Invalid request path'
        'fragment'     | '/items#heading' || 'Invalid request path'
        'short escape' | '/items/%2' || 'Invalid request path'
        'bad escape'   | '/items?x=%zz' || 'Invalid request path'
        'raw control'  | '/items\n' || 'Invalid request path'
        'raw space'    | '/items?x=a b' || 'Invalid request path'
        'raw Unicode'  | '/café' || 'Invalid request path'
    }

    def "request target enforces the ASCII byte ceiling with #count bytes across path and query"() {
        given:
        def target = queryTarget(count)
        def body = bytes('')

        when:
        def result = freeze(target, [], body)

        then:
        verifyAll {
            def actualMessage = result.failure?.message
            boolean pathMatches = result.value?.path() == expectedPath
            boolean headersMatch = result.value?.headers() == expectedHeaders
            actualMessage == message
            pathMatches
            headersMatch
        }

        where:
        count            || message                | expectedPath                 | expectedHeaders
        TARGET_LIMIT     || null                   | '/path?q=' + 'x' * 8_184    | []
        TARGET_LIMIT + 1 || 'Request target exceeds the byte limit' | null                         | null
    }

    def "#profile header count accepts its exact cap"() {
        given:
        def bounds = withItems(cap)
        def headers = Collections.nCopies(cap, header('X', ''))
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        def result = freeze('/', headers, bytes(''), construction, bounds)

        then:
        verifyAll {
            def failure = result.failure
            def headerCount = result.value?.headers()?.size()
            failure == null
            headerCount == cap
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        profile   | construction                      | cap
        'default' | ConstructionEntryPoint.DEFAULT    | HEADER_COUNT_LIMIT
        'smaller' | ConstructionEntryPoint.CONFIGURED | 2
        'larger'  | ConstructionEntryPoint.CONFIGURED | 1_025
    }

    def "#profile header count refuses the first excess before traversal"() {
        given:
        def bounds = withItems(cap)
        def headers = unreadableList(cap + 1)
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        def result = freeze('/', headers, bytes(''), construction, bounds)

        then:
        verifyAll {
            def actualMessage = result.failure?.message
            boolean requestAbsent = result.value == null
            actualMessage == 'Collection exceeds the construction item limit'
            requestAbsent
            log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'header count')
        }

        cleanup:
        log?.close()

        where:
        profile   | construction                      | cap
        'default' | ConstructionEntryPoint.DEFAULT    | HEADER_COUNT_LIMIT
        'smaller' | ConstructionEntryPoint.CONFIGURED | 2
        'larger'  | ConstructionEntryPoint.CONFIGURED | 1_025
    }

    def "header block counts separators and line endings with #length value bytes"() {
        given:
        def headers = [header('X', 'a'), header('Y', 'b' * length)]
        def body = bytes('')

        when:
        def result = freeze('/', headers, body)

        then:
        verifyAll {
            def actualMessage = result.failure?.message
            def names = result.value?.headers()*.name()
            def lengths = result.value?.headers()*.value()*.length()
            actualMessage == message
            names == expectedNames
            lengths == expectedLengths
        }

        where:
        length                                           || message                               | expectedNames | expectedLengths
        HEADER_BLOCK_LIMIT - 'X: a\r\nY: \r\n'.length()     || null                                  | ['X', 'Y']     | [1, 32_757]
        HEADER_BLOCK_LIMIT - 'X: a\r\nY: \r\n'.length() + 1 || 'Header block exceeds the byte limit' | null           | null
    }

    def "freeze refuses #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        frozenRequest(path: target, headers: headers, body: bytes(PROBE))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule, subject)

        cleanup:
        log?.close()

        where:
        scenario              | target                              | headers                                                          || message                                          | rule | subject
        'target syntax'       | '/' + PROBE + '#fragment'          | []                                                               || 'Invalid request path'                            | RefusalRule.INVALID_SYNTAX.label() | 'request target'
        'target byte ceiling' | '/' + PROBE + ('x' * TARGET_LIMIT) | []                                                               || 'Request target exceeds the byte limit'                            | RefusalRule.LIMIT_EXCEEDED.label() | 'request target'
        'header count'        | '/' + PROBE                        | Collections.nCopies(HEADER_COUNT_LIMIT + 1, header('X', PROBE)) || 'Collection exceeds the construction item limit'  | RefusalRule.LIMIT_EXCEEDED.label() | 'header count'
        'header block bytes'  | '/' + PROBE                        | [oversizedHeaderBlockField()]               || 'Header block exceeds the byte limit'             | RefusalRule.LIMIT_EXCEEDED.label() | 'header block bytes'
        'authorization'       | '/' + PROBE                        | [header('Authorization', PROBE)]                                  || 'Request header is owned by transport'           | RefusalRule.CONSTRAINT.label() | 'request header'
        'cookie'              | '/' + PROBE                        | [header('cOoKiE', PROBE)]                                         || 'Request header is owned by transport'           | RefusalRule.CONSTRAINT.label() | 'request header'
        'host'                | '/' + PROBE                        | [header('HOST', PROBE)]                                           || 'Request header is owned by transport'           | RefusalRule.CONSTRAINT.label() | 'request header'
        'interleaved fields'  | '/' + PROBE                        | [header('X', PROBE), header('Y', ''), header('x', PROBE)]      || 'Repeated header is interleaved'                  | RefusalRule.INTERLEAVED_REPEATED_FIELD.label() | 'header grouping'
    }

    def "freeze builds nothing for a caller-supplied #name header through the #construction entry because propagation belongs to the transport"() {
        when:
        def result = freeze('/propagation', [header(name, 'caller-value')], bytes(PROBE), construction)

        then:
        verifyAll {
            result.value() == null
            result.failure().message == 'Request header is owned by transport'
        }

        where:
        [name, construction] << [['traceparent', 'TraceParent', 'tracestate', 'baggage', 'BAGGAGE'], ConstructionEntryPoint.values().toList()].combinations()
    }

    def "rendering a frozen request omits the path and caller header value"() {
        given:
        def request = frozenRequest(path: '/tenant/personal-path', headers: [header('X-Note', 'private-note')], body: bytes('text'))

        when:
        def rendered = request.toString()

        then:
        !rendered.contains('personal-path')
        !rendered.contains('private-note')
    }

    def "valid freeze retains its target headers and body without a refusal event"() {
        given:
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        def request = frozenRequest(path: '/' + PROBE, headers: [header('X', PROBE)], body: bytes(PROBE))

        then:
        request.path() == '/' + PROBE
        request.headers()*.value() == [PROBE]
        request.body() == bytes(PROBE)
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    private static RequestResult freeze(String path, List<Header> headers, Bytes body, ConstructionEntryPoint construction = ConstructionEntryPoint.DEFAULT,
                                        ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        try {
            def fields = [path: path, headers: headers, body: body]
            def request = construction.invoke({ frozenRequest(fields) }, { boundedFrozenRequest(fields, bounds) })
            new RequestResult(request, null)
        } catch (IllegalArgumentException refusal) {
            new RequestResult(null, refusal)
        }
    }

    private record RequestResult(FrozenRequest value, IllegalArgumentException failure) {}

    def "frozen request equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = frozenRequest(path: '/query', headers: [header('X-Mode', 'normal'), header('X-Trace', 'detail')], body: bytes('input'))
        def compared = method?.with { verb ->
            boundedFrozenRequest([method: verb, path: path, headers: headers, body: bytes(content)], bounds)
        }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        component               | method          | path      | headers                                                          | content || equal
        'equivalent components' | HttpMethod.POST | '/query'  | [header('X-Mode', 'normal'), header('X-Trace', 'detail')]         | 'input' || true
        'method'                | HttpMethod.GET  | '/query'  | [header('X-Mode', 'normal'), header('X-Trace', 'detail')]         | 'input' || false
        'target'                | HttpMethod.POST | '/report' | [header('X-Mode', 'normal'), header('X-Trace', 'detail')]         | 'input' || false
        'header value'          | HttpMethod.POST | '/query'  | [header('X-Mode', 'extended'), header('X-Trace', 'detail')]       | 'input' || false
        'header name spelling'  | HttpMethod.POST | '/query'  | [header('x-mode', 'normal'), header('X-Trace', 'detail')]         | 'input' || false
        'header count'          | HttpMethod.POST | '/query'  | [header('X-Mode', 'normal')]                                      | 'input' || false
        'header order'          | HttpMethod.POST | '/query'  | [header('X-Trace', 'detail'), header('X-Mode', 'normal')]         | 'input' || false
        'body'                  | HttpMethod.POST | '/query'  | [header('X-Mode', 'normal'), header('X-Trace', 'detail')]         | 'other' || false
        'null'                  | null | '/query'  | [header('X-Mode', 'normal'), header('X-Trace', 'detail')]         | 'input' || false
    }


    private static String queryTarget(int size) {
        def prefix = '/path?q='
        prefix + 'x' * (size - prefix.length())
    }
    private static Header oversizedHeaderBlockField() {
        def value = PROBE + ('x' * HEADER_BLOCK_LIMIT)
        Header.builder(withHeaderFieldBytes(value.length())).name('X').value(value).build()
    }

}
