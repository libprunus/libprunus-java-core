package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.cacheProfile
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableSet

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import spock.lang.Specification

class RouteCacheRestrictionsSpec extends Specification {
    def "owns the route cache profiles at their item limit"() {
        given:
        def bounds = withItems(cap)
        def source = profiles(cap)
        def expected = Set.copyOf(source)

        when:
        def restrictions = construction.invoke({ new RouteCacheRestrictions(Set.of(CacheUse.REUSE), source) }, { new RouteCacheRestrictions(Set.of(CacheUse.REUSE), source, bounds) })
        source.clear()

        then:
        verifyAll {
            restrictions.profiles().size() == expected.size()
            restrictions.profiles().every { expected.contains(it) }
            restrictions.allowedUses() == Set.of(CacheUse.REUSE)
        }


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "rejects the first cache profile over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def source = unreadableSet(cap + 1)

        when:
        construction.invoke({ new RouteCacheRestrictions(Set.of(CacheUse.REUSE), source) }, { new RouteCacheRestrictions(Set.of(CacheUse.REUSE), source, bounds) })

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    private static Set<CacheProfile> profiles(int count) {
        (0..<count).collect { cacheProfile(false, 'kite-cache-' + it) }.toSet()
    }

    def "route cache restrictions equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = new RouteCacheRestrictions(Set.of(CacheUse.REUSE), Set.of(cacheProfile(false, 'domain-primary')))
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> new RouteCacheRestrictions(Set.of(CacheUse.REUSE), new LinkedHashSet<>(original.profiles()), bounds)
            case Difference.ALLOWED_USES -> new RouteCacheRestrictions(Set.of(CacheUse.DISABLED), original.profiles(), bounds)
            case Difference.PROFILES -> new RouteCacheRestrictions(Set.of(CacheUse.REUSE), Set.of(cacheProfile(false, 'domain-secondary')), bounds)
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
        Difference.ALLOWED_USES || false
        Difference.PROFILES || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        ALLOWED_USES,
        PROFILES,
        ABSENT
    }
}
