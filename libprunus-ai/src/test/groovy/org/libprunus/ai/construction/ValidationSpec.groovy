package org.libprunus.ai.construction

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class ValidationSpec extends Specification {
    def "a null entry in a #kind logs its owning collection subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        Validation.DEFAULT.copyOf(supplied, 'construction entries')

        then:
        thrown(NullPointerException)
        log.assertRefusal(RefusalRule.REQUIRED_ENTRY_MISSING.label(), 'construction entries')
        supplied.size() == 2
        supplied.contains(null)

        cleanup:
        log?.close()

        where:
        kind   | supplied
        'list' | ['entry', null]
        'set'  | ['entry', null] as Set
    }

    def "a null value in a map logs its owning collection subject and leaves the caller map unchanged"() {
        given:
        def supplied = [entry: 'value', missing: null]
        def log = new RefusalLogCapture()

        when:
        Validation.DEFAULT.copyOf(supplied, 'construction entries')

        then:
        thrown(NullPointerException)
        log.assertRefusal(RefusalRule.REQUIRED_ENTRY_MISSING.label(), 'construction entries')
        supplied.size() == 2
        supplied.containsKey('missing')
        supplied.missing == null

        cleanup:
        log?.close()
    }
}
