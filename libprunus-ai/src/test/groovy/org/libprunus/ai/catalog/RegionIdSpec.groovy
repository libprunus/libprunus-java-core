package org.libprunus.ai.catalog

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.unrestrictedIdentifiers
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withRegionLength
import static org.libprunus.ai.identity.fixture.RegisteredIdentifierBoundary.UNICODE_WITH_SPACES

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class RegionIdSpec extends Specification {
    def "retains #text as an exact original region"() {
        when:
        def identifier = new RegionId(text, bounds)

        then:
        identifier.text() == text

        where:
        text                      | bounds
        'R'.repeat(64)          | PROFILE
        'North-2'              | unrestrictedIdentifiers()
    }

    def "the original region alphabet refuses Unicode even under the generic opt-out"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new RegionId(UNICODE_WITH_SPACES, unrestrictedIdentifiers())

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid region'
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), 'region', UNICODE_WITH_SPACES)

        cleanup:
        log?.close()
    }

    def "rejects #invalid as an original region"() {
        given:

        when:
        new RegionId(text)

        then:
        def refusal = thrown(exception)
        refusal.message == message

        where:
        invalid                   | text      || exception | message
        'empty text'              | ''        || IllegalArgumentException | 'Invalid region'
        'the first excess length' | 'R'.repeat(65) || IllegalArgumentException | 'Invalid region'
    }

    def "original region accepts the selected length cap"() {
        given:
        def bounds = withRegionLength(cap)
        def text = 'R' * cap

        when:
        def identifier = new RegionId(text, bounds)

        then:
        identifier.text() == text

        where:
        cap << [8, 64]
    }

    def "original region refuses the first UTF-16 unit over the selected cap"() {
        given:
        def bounds = withRegionLength(cap)
        def text = 'R' * (cap + 1)

        when:
        new RegionId(text, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid region'

        where:
        cap << [8, 64]
    }
}
