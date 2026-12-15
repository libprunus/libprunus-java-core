package org.libprunus.ai.construction

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withRegionLength
import static org.libprunus.ai.cost.fixture.CostFacts.match
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpointBuilder

import org.libprunus.ai.catalog.RegionId
import org.libprunus.ai.cost.PriceMatch
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.EndpointRegistration
import spock.lang.Specification

class RegionConstructionBoundsIntegrationSpec extends Specification {
    def "#entry retains a region at the #profile original-region limit without a refusal"() {
        given:
        def region = 'R'.repeat(profile.cap)
        def log = new RefusalLogCapture(entry.logger)

        when:
        def retained = entry.buildRegion(profile.bounds, region)

        then:
        verifyAll {
            retained == region
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        [entry, profile] << [Entry.values().toList(), Profile.values().toList()].combinations()
    }

    def "#entry refuses the first UTF-16 unit beyond the #profile region limit"() {
        given:
        def region = PROBE + 'R'.repeat(profile.cap + 1 - PROBE.length())
        def log = new RefusalLogCapture(entry.logger)

        when:
        entry.buildRegion(profile.bounds, region)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Invalid region'
            log.assertRefusal(RefusalRule.UTF16_LENGTH_LIMIT.label(), 'region', PROBE)
        }

        cleanup:
        log?.close()

        where:
        [entry, profile] << [Entry.values().toList(), Profile.values().toList()].combinations()
    }

    def "#entry rejects #sample with the original region rule even under unrestricted identifiers"() {
        given:
        def bounds = ConstructionBounds.builder()
            .identifierAlphabet(ConstructionBounds.IdentifierAlphabet.UNRESTRICTED).build()
        def log = new RefusalLogCapture(entry.logger)

        when:
        entry.buildRegion(bounds, text)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid region'
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), 'region')

        cleanup:
        log?.close()

        where:
        [entry, [sample, text]] << [Entry.values().toList(), [['empty text', ''], ['Unicode', 'Région']]].combinations()
    }

    def "price matching and catalog registration keep the endpoint region's original spelling"() {
        given:
        def region = 'North_2.eu-west'
        def endpoint = endpointBuilder(region: region).build()
        def selected = match(region: endpoint.region())

        when:
        def key = new RegionId(endpoint.region())

        then:
        selected.region() == key.text()
        selected == match(region: region)
        selected != match(region: 'north_2.eu-west')
    }

    private enum Entry {
        ENDPOINT(RuleRefusal.name), PRICE(RuleRefusal.name), CATALOG(RuleRefusal.name)

        final String logger

        Entry(String logger) {
            this.logger = logger
        }

        String buildRegion(ConstructionBounds bounds, String region) {
            switch (this) {
                case ENDPOINT -> endpointBuilder([region: region], Set.of(), EndpointRegistration.builder(bounds)).build().region()
                case CATALOG -> new RegionId(region, bounds).text()
                case PRICE -> match([region: region], PriceMatch.builder(bounds)).region()
            }
        }
    }

    private enum Profile {
        DEFAULT(64, ConstructionBounds.PROFILE),
        LOWERED(23, withRegionLength(23)),
        RAISED(64, withRegionLength(67))

        final int cap
        final ConstructionBounds bounds

        Profile(int cap, ConstructionBounds bounds) {
            this.cap = cap
            this.bounds = bounds
        }
    }
}
