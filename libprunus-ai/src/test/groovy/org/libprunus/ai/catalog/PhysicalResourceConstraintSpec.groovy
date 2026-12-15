package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyBuilder

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class PhysicalResourceConstraintSpec extends Specification {
    def "refuses a missing #subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new PhysicalResourceConstraint(scope, topology)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        scope                                        | topology                  || subject                   | message
        null                                         | topologyBuilder().build() || 'physical resource scope' | 'Physical resource scope is required'
        new CapabilityScope(SINGLE, Optional.empty()) | null                      || 'slot topology'           | 'Slot topology is required'
    }
}
