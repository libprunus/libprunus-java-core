package org.libprunus.ai.client

import static org.libprunus.ai.request.fixture.RequestTestData.*

import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.request.ToolReference
import org.libprunus.core.bytes.Bytes
import spock.lang.AutoCleanup
import spock.lang.Specification

class ToolProjectionIntegrationSpec extends Specification {
    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'reordering registered tools preserves their frozen wire definitions and final binding table'() {
        given:
        def client = host.client()
        def first = toolBuilder(reference: new ToolReference('read.map', Bytes.copyOf(new byte[DIGEST_BYTES]))).build()
        def second = toolBuilder(reference: new ToolReference('sort', Bytes.copyOf(new byte[DIGEST_BYTES]))).build()
        def original = client.prepare(host.request(tools: offeredTools(tools: [first, second]))).call()

        when:
        def reordered = client.prepare(host.request(tools: offeredTools(tools: [second, first]))).call()

        then:
        verifyAll {
            reordered.request().body() == original.request().body()
            reordered.decoding().tools() == [read_map: first.reference(), sort: second.reference()]
            host.peer.requests().empty
        }
    }

    def 'distinct tool references that project to the same final name refuse the whole request'() {
        given:
        def client = host.client()
        def first = toolBuilder(reference: new ToolReference('read.map', Bytes.copyOf(new byte[DIGEST_BYTES]))).build()
        def second = toolBuilder(reference: new ToolReference('read_map', Bytes.copyOf(new byte[DIGEST_BYTES]))).build()

        when:
        def result = client.prepare(host.request(tools: offeredTools(tools: [first, second])))

        then:
        result == new Preparation.Refused(PreparationProblem.SCHEMA_OR_TOOL_LIMIT)
        host.peer.requests().empty
    }
}
