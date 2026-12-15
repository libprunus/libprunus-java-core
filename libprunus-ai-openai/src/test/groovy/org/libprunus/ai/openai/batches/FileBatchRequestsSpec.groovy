package org.libprunus.ai.openai.batches

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.catalog.RetentionMechanism.REMOTE_FILE
import static org.libprunus.ai.catalog.RetentionMechanism.STORED_RESPONSE
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE

import java.time.Duration
import org.libprunus.ai.catalog.*
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.identity.RemoteBatchId
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.openai.responses.ResponsesWire
import org.libprunus.ai.protocol.BatchProtocol.ExactObject
import org.libprunus.ai.protocol.BatchProtocol.Locator
import org.libprunus.ai.protocol.BlockEncoding
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.ai.wire.Header
import org.libprunus.ai.wire.HttpMethod
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class FileBatchRequestsSpec extends Specification {

    private static final int ROUTE_BYTES = 2048
    private static final String BODY = '{"input":"Café","weight":1.00}'
    private static final String ROW = '{"custom_id":"leaf","method":"POST","url":"/v1/responses","body":' + BODY + '}'

    def 'refuses a file batch route when one required fact is absent'() {
        given:
        def facts = route(fileRetention: fileRetention, batch: batch)
        FileBatchRequests requests

        when:
        requests = new FileBatchRequests(facts, PROFILE)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == diagnostic
        requests == null

        where:
        fileRetention | batch || diagnostic
        false         | true  || 'Remote file retention facts are required'
        true          | false || 'File batch limits are required'
    }

    def 'writes one compact Responses member at the exact UTF-8 limit and preserves body field order and numerals'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        def formattedBody = bytes(BODY.replace(',', ',\n'))
        def expected = bytes(ROW)

        when:
        def encoded = requests.encodeMember(new CustomId('leaf'), member(formattedBody), expected.size())

        then:
        encoded == new BlockEncoding.Written(expected)
    }

    def 'withholds the complete member when the encoded line is one byte too large'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        BlockEncoding line

        when:
        line = requests.encodeMember(new CustomId('leaf'), member(bytes(BODY)), bytes(ROW).size() - 1)

        then:
        line == BlockEncoding.Problem.TOO_LARGE
    }

    def 'withholds the member when the Responses body is not one strict JSON object'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        BlockEncoding line

        when:
        line = requests.encodeMember(new CustomId('leaf'), member(bytes(body)), ROUTE_BYTES)

        then:
        line == BlockEncoding.Problem.INVALID

        where:
        body << ['[]', '{} {}', '{"input":"one","input":"two"}', '{"input":']
    }

    private static FrozenRequest member(Bytes body, HttpMethod method = HttpMethod.POST,
            String path = '/v1/responses', String media = 'application/json') {
        def header = Header.builder(PROFILE).name('Content-Type').value(media).build()
        new FrozenRequest(method, path, [header], body)
    }

    def 'withholds the member for an incompatible target, header or response delivery'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        def frozen = member(bytes(body), method, path, media)
        BlockEncoding line

        when:
        line = requests.encodeMember(new CustomId('leaf'), frozen, ROUTE_BYTES)

        then:
        line == diagnostic

        where:
        method          | path            | media               | body              || diagnostic
        HttpMethod.GET  | '/v1/responses' | 'application/json'  | '{}'              || BlockEncoding.Problem.BINDING_MISMATCH
        HttpMethod.POST | '/v1/files'     | 'application/json'  | '{}'              || BlockEncoding.Problem.BINDING_MISMATCH
        HttpMethod.POST | '/v1/responses' | 'text/plain'        | '{}'              || BlockEncoding.Problem.INVALID
        HttpMethod.POST | '/v1/responses' | 'application/json'  | '{"stream":true}' || BlockEncoding.Problem.INVALID
    }

    def 'a member permits a false top-level stream flag and leaves nested fields untouched'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        def body = '{"stream":false,"metadata":{"stream":true,"tags":[null,"météo",3]}}'
        def expected = '{"custom_id":"leaf","method":"POST","url":"/v1/responses","body":' + body + '}'

        when:
        def line = requests.encodeMember(new CustomId('leaf'), member(bytes(body)), bytes(expected).size())

        then:
        line == new BlockEncoding.Written(bytes(expected))
    }

    def 'member encoding refuses headers that would be discarded by JSONL projection'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        def headers = fields.collect { name, value -> Header.builder(PROFILE).name(name).value(value).build() }
        def request = FrozenRequest.builder(PROFILE).method(HttpMethod.POST).path('/v1/responses')
            .headers(headers).body(bytes(BODY)).build()

        when:
        def line = requests.encodeMember(new CustomId('leaf'), request, ROUTE_BYTES)

        then:
        line == BlockEncoding.Problem.INVALID

        where:
        fields << [[:], ['Accept': 'application/json'], ['Content-Type': 'application/json', 'Accept': 'application/json']]
    }

    def 'each stage of member encoding refuses when the effective byte budget cannot hold the complete line'() {
        given:
        def requests = new FileBatchRequests(route(requestBytes: routeBytes), PROFILE)
        def request = member(bytes(body))

        when:
        def line = requests.encodeMember(new CustomId('leaf'), request, budget)

        then:
        line == BlockEncoding.Problem.TOO_LARGE

        where:
        body | routeBytes | budget
        '{}' | ROUTE_BYTES | 0
        BODY | ROUTE_BYTES | bytes(BODY).size() - 1
        '{}' | ROUTE_BYTES | 3
        '{}' | ROUTE_BYTES | 22
        '{}' | ROUTE_BYTES | 37
        '{}' | ROUTE_BYTES | 55
        '{}' | ROUTE_BYTES | 61
        BODY | bytes(ROW).size() - 1 | ROUTE_BYTES
    }

    def 'the member target, the creation endpoint and the Responses wire path name the same external path'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)

        when:
        def line = requests.encodeMember(new CustomId('leaf'), member(bytes('{}')), ROUTE_BYTES)
        def creation = requests.encodeCreation(new RemoteFileId('file-leaf'))

        then:
        verifyAll {
            line == new BlockEncoding.Written(bytes('{"custom_id":"leaf","method":"POST","url":"/v1/responses","body":{}}'))
            new String(creation.body().toArray(), UTF_8).contains('"endpoint":"/v1/responses"')
            ResponsesWire.PATH == '/v1/responses'
        }
    }

    def 'frames the JSONL file and batch purpose as separate named parts on the Files route'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)

        when:
        def framing = requests.uploadFraming('b-cafe')

        then:
        verifyAll {
            framing.target().method() == HttpMethod.POST
            framing.target().path() == '/v1/files'
            framing.target().headers().collect { [it.name(), it.value()] } ==
                [['Content-Type', 'multipart/form-data; boundary=b-cafe']]
            framing.target().body().size() == 0
            framing.partHeaders() == bytes('Content-Disposition: form-data; name="file"; filename="input.jsonl"\r\n' +
                'Content-Type: application/jsonl\r\n\r\n')
            framing.trailingPayload().orElseThrow() ==
                bytes('Content-Disposition: form-data; name="purpose"\r\n\r\nbatch')
        }
    }

    def 'refuses an invalid multipart boundary before returning the upload target'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        def framing

        when:
        framing = requests.uploadFraming(boundary)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid multipart boundary'
        framing == null

        where:
        boundary << ['', 'b-\r\nx', 'x' * 71]
    }

    def 'freezes creation with the original input file, Responses endpoint and 24-hour window'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)

        when:
        def request = requests.encodeCreation(new RemoteFileId('file-leaf'))

        then:
        verifyAll {
            request.method() == HttpMethod.POST
            request.path() == '/v1/batches'
            request.headers().collect { [it.name(), it.value()] } == [['Content-Type', 'application/json']]
            request.body() == bytes('{"input_file_id":"file-leaf","endpoint":"/v1/responses","completion_window":"24h"}')
        }
    }

    def 'refuses creation if the request cannot include the original file, endpoint and completion window together'() {
        given:
        def requests = new FileBatchRequests(route(requestBytes: budget), PROFILE)
        FrozenRequest request

        when:
        request = requests.encodeCreation(new RemoteFileId('file-leaf'))

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'File batch request exceeds its limit'
            request == null
        }

        where:
        budget << [3, 36, 64, 81]
    }

    def 'addresses the original batch as one opaque segment in a bodyless status read'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)

        when:
        def request = requests.encodeStatus(new RemoteBatchId('leaf +?é'))

        then:
        verifyAll {
            request.method() == HttpMethod.GET
            request.path() == '/v1/batches/leaf%20%2B%3F%C3%A9'
            request.headers().empty
            request.body().size() == 0
        }
    }

    def 'refuses ambiguous batch segments before returning a status request'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        def request

        when:
        request = requests.encodeStatus(new RemoteBatchId(id))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid path segment'
        request == null

        where:
        id << ['.', '..', 'leaf/stem', 'leaf\\stem', 'leaf%2Fstem', 'leaf\nstem']
    }

    def 'addresses result content and cleanup by the immutable file ID as one opaque segment'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        def object = new ExactObject(new RemoteFileId('file +?é'), new Locator.Immutable())

        when:
        def read = requests.encodeRead(object)
        def cleanup = requests.encodeCleanup(object)

        then:
        verifyAll {
            read.method() == HttpMethod.GET
            read.path() == '/v1/files/file%20%2B%3F%C3%A9/content'
            read.headers().empty
            read.body().size() == 0
            cleanup.method() == HttpMethod.DELETE
            cleanup.path() == '/v1/files/file%20%2B%3F%C3%A9'
            cleanup.headers().empty
            cleanup.body().size() == 0
        }
    }

    def 'refuses ambiguous file segments before returning a read or cleanup request'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        def object = new ExactObject(new RemoteFileId(id), new Locator.Immutable())
        def request

        when:
        request = read ? requests.encodeRead(object) : requests.encodeCleanup(object)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid path segment'
        request == null

        where:
        [read, id] << [[true, false], ['.', '..', 'leaf/stem', 'leaf\\stem', 'leaf%2Fstem', 'leaf\nstem']].combinations()
    }

    def 'refuses a versioned locator because Files objects are addressed by identifier only'() {
        given:
        def requests = new FileBatchRequests(route(), PROFILE)
        def object = new ExactObject(new RemoteFileId('leaf'), new Locator.Versioned('generation', PROFILE))
        def request

        when:
        request = read ? requests.encodeRead(object) : requests.encodeCleanup(object)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Files objects are addressed by identifier only'
        request == null

        where:
        read << [true, false]
    }

    private static RouteConstraints route(Map options = [:]) {
        def retention = RetentionBounds.builder().minimumLife(Duration.ZERO)
            .maximumRetention(Duration.ofDays(1)).erasures([] as Set).build()
        def mechanisms = [(STORED_RESPONSE): retention]
        if (options.get('fileRetention', true)) {
            mechanisms[REMOTE_FILE] = retention
        }
        def route = RouteConstraints.builder().retention(RetentionPolicy.builder().mechanisms(mechanisms).build())
            .cache(new RouteCacheRestrictions([] as Set, [] as Set))
            .transport(new TransportLimits(options.get('requestBytes', ROUTE_BYTES), ReceptionLimits.builder().build()))
        if (options.get('batch', true)) {
            route.batch(new BatchLimits(2, Duration.ofDays(1)))
        }
        route.build()
    }

    private static Bytes bytes(String text) {
        Bytes.copyOf(text.getBytes(UTF_8))
    }
}
