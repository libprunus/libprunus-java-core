package org.libprunus.ai.catalog

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.unrestrictedIdentifiers
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.identity.fixture.RegisteredIdentifierBoundary.AT_CAP
import static org.libprunus.ai.identity.fixture.RegisteredIdentifierBoundary.OVER_CAP
import static org.libprunus.ai.identity.fixture.RegisteredIdentifierBoundary.UNICODE_WITH_SPACES

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class ErasureMethodIdSpec extends Specification {
    def "retains #text as an exact registered identifier"() {
        when:
        def identifier = new ErasureMethodId(text, bounds)

        then:
        identifier.text() == text

        where:
        text                      | bounds
        AT_CAP.dropRight(1) + '~' | PROFILE
        UNICODE_WITH_SPACES       | unrestrictedIdentifiers()
    }

    def "the default alphabet refuses the same Unicode identifier"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new ErasureMethodId(UNICODE_WITH_SPACES)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Registered identifier must use visible ASCII'
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), 'erasure method', UNICODE_WITH_SPACES)

        cleanup:
        log?.close()
    }

    def "rejects #invalid as a registered identifier"() {
        given:

        when:
        new ErasureMethodId(text)

        then:
        def refusal = thrown(exception)
        refusal.message == message

        where:
        invalid                   | text      || exception | message
        'empty text'              | ''        || IllegalArgumentException | 'Invalid registered identifier'
        'the first excess length' | OVER_CAP  || IllegalArgumentException | 'Invalid registered identifier'
    }

    def "registered identifier accepts the selected length cap"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * cap

        when:
        def identifier = new ErasureMethodId(text, bounds)

        then:
        identifier.text() == text

        where:
        cap << [8, 257]
    }

    def "registered identifier refuses the first UTF-16 unit over the selected cap"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * (cap + 1)

        when:
        new ErasureMethodId(text, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'

        where:
        cap << [8, 257]
    }
}
