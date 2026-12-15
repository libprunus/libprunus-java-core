package org.libprunus.ai.catalog

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class AdapterIdentitySpec extends Specification {
    def "refuses a missing #subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new AdapterIdentity(name, version)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        name                    | version                    || subject           | message
        null                    | new AdapterVersion('v1')   || 'adapter name'   | 'Adapter name is required'
        new AdapterName('kite') | null                       || 'adapter version' | 'Adapter version is required'
    }
}
