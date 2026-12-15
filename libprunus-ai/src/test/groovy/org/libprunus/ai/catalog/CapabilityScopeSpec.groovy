package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class CapabilityScopeSpec extends Specification {
    def "refuses a missing #subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new CapabilityScope(route, invocation)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        route  | invocation       || subject                         | message
        null   | Optional.empty() || 'capability route'              | 'Capability route is required'
        SINGLE | null             || 'capability invocation option'  | 'Capability invocation option is required'
    }
}
