package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableSet

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import spock.lang.Specification

class RegionCoverageSpec extends Specification {
    def "owns allowed regions at the item limit"() {
        given:
        def bounds = withItems(cap)
        def source = regions(cap)
        def expected = Set.copyOf(source)

        when:
        def coverage = construction.invoke({ new RegionCoverage(source, Residency.PINNED_REGION) }, { new RegionCoverage(source, Residency.PINNED_REGION, bounds) })
        source.clear()

        then:
        verifyAll {
            coverage.allowed().size() == expected.size()
            coverage.allowed().every { expected.contains(it) }
            coverage.guarantee() == Residency.PINNED_REGION
        }


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "rejects the first allowed region over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def source = unreadableSet(cap + 1)

        when:
        construction.invoke({ new RegionCoverage(source, Residency.PINNED_REGION) }, { new RegionCoverage(source, Residency.PINNED_REGION, bounds) })

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    private static Set<RegionId> regions(int count) {
        (0..<count).collect { new RegionId('kite-region-' + it) }.toSet()
    }

    def "region coverage equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = new RegionCoverage(Set.of(new RegionId('north')), Residency.PINNED_REGION)
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> new RegionCoverage(Set.of(new RegionId('north')), Residency.PINNED_REGION, bounds)
            case Difference.REGIONS -> new RegionCoverage(Set.of(new RegionId('south')), Residency.PINNED_REGION, bounds)
            case Difference.GUARANTEE -> new RegionCoverage(original.allowed(), Residency.DECLARED_REGION, bounds)
            case Difference.ABSENT -> null
        }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        component || equal
        Difference.EQUIVALENT_COMPONENTS || true
        Difference.REGIONS || false
        Difference.GUARANTEE || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        REGIONS,
        GUARANTEE,
        ABSENT
    }
}
