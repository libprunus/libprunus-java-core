package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.resourceLimit

import spock.lang.Specification

class ResourceLimitSpec extends Specification {
    def "preserves the resource maximum, unit and applicability at either positive range edge"() {
        given:
        def scope = new CapabilityScope(SINGLE, Optional.of(InvocationKind.CONTINUATION))

        when:
        def limit = resourceLimit(maximum: maximum, scope: scope)

        then:
        verifyAll {
            limit.maximum() == maximum
            limit.kind() == ResourceKind.REQUEST
            limit.unit() == ResourceUnit.BYTES
            limit.scope() == scope
        }

        where:
        maximum << [1L, Long.MAX_VALUE]
    }

    def "rejects a nonpositive resource maximum"() {
        given:
        def scope = new CapabilityScope(SINGLE, Optional.empty())

        when:
        resourceLimit(maximum: maximum, scope: scope)

        then:
        def refusal = thrown(exception)
        refusal.message == 'Resource maximum must be positive'

        where:
        maximum || exception
        0L      || IllegalArgumentException
        -1L     || IllegalArgumentException
    }
}
