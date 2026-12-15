package org.libprunus.ai.construction

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Isolated
import spock.lang.Specification

@Isolated
class ValidationLocaleIntegrationSpec extends Specification {
    def "a Turkish default locale leaves refusal capitalization and the logged subject stable"() {
        given:
        def previous = Locale.getDefault()
        def previousDisplay = Locale.getDefault(Locale.Category.DISPLAY)
        def previousFormat = Locale.getDefault(Locale.Category.FORMAT)
        Locale.setDefault(Locale.forLanguageTag('tr'))
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        Validation.DEFAULT.requireNonnegative(-1L, 'istanbul index')

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Istanbul index must be nonnegative'
            log.assertRefusal(RefusalRule.NONNEGATIVE.label(), 'istanbul index')
        }

        cleanup:
        Locale.setDefault(previous)
        Locale.setDefault(Locale.Category.DISPLAY, previousDisplay)
        Locale.setDefault(Locale.Category.FORMAT, previousFormat)
        log?.close()
    }
}
