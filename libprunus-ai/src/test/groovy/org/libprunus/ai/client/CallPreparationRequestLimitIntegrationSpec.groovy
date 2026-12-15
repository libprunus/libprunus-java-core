package org.libprunus.ai.client

import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.catalog.CapabilityScope
import org.libprunus.ai.catalog.InvocationKind
import org.libprunus.ai.catalog.ResourceKind
import org.libprunus.ai.catalog.ResourceLimit
import org.libprunus.ai.catalog.ResourceUnit
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.protocol.SingleCallProjection
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.ai.wire.HttpMethod
import spock.lang.AutoCleanup
import spock.lang.Specification

class CallPreparationRequestLimitIntegrationSpec extends Specification {
    private static final int ADMITTED_UNITS = 48
    private enum Encoding { COMPLETE, OVERSIZED, FAILED }

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'the original wire body must satisfy the scoped request byte limit even after provider encoding'() {
        given:
        def scope = new CapabilityScope(host.operationRoute, Optional.of(InvocationKind.ANSWER_ONLY))
        def requestLimit = new ResourceLimit(ResourceKind.REQUEST, ADMITTED_UNITS, ResourceUnit.BYTES, scope)
        def inputLimit = limit(ResourceKind.INPUT)
        def calls = []
        def body = utf8('x' * (encoding == Encoding.OVERSIZED ? ADMITTED_UNITS + 1 : ADMITTED_UNITS))
        def client = host.client(limits: [inputLimit, requestLimit], encoding: { input, budget ->
            calls.add(budget.maximumBytes())
            if (encoding == Encoding.FAILED) throw new IllegalArgumentException('Provider could not encode the request')
            def wire = FrozenRequest.builder(ConstructionBounds.PROFILE).method(HttpMethod.POST)
                .path('/generate').headers([]).body(body).build()
            return { -> wire } as SingleCallProjection.Encoding.Encoded
        })

        when:
        def result = client.prepare(host.request())

        then:
        verifyAll {
            calls == [ADMITTED_UNITS]
            if (problem == null) {
                assert result instanceof Preparation.Prepared
                assert result.call().request().body() == body
            } else {
                assert result == new Preparation.Refused(problem)
            }
            host.peer.requests().isEmpty()
        }

        where:
        encoding            || problem
        Encoding.COMPLETE  || null
        Encoding.OVERSIZED || PreparationProblem.REQUEST_TOO_LARGE
        Encoding.FAILED    || PreparationProblem.TRANSPORT_UNREPRESENTABLE
    }

    private ResourceLimit limit(ResourceKind kind) {
        new ResourceLimit(kind, ADMITTED_UNITS, ResourceUnit.TOKENS, new CapabilityScope(host.operationRoute, Optional.empty()))
    }
}
