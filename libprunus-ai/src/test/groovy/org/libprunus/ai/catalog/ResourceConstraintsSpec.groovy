package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.resourceLimit
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyBuilder
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import spock.lang.Specification

class ResourceConstraintsSpec extends Specification {
    private enum ConstraintCollection {
        LIMITS,
        PHYSICAL

        ResourceConstraints.Builder set(ResourceConstraints.Builder builder, List entries) {
            switch (this) {
                case LIMITS: return builder.limits(entries).physical([])
                case PHYSICAL: return builder.limits([]).physical(entries)
            }
            throw new AssertionError(this)
        }

        List<?> entries(int count) {
            switch (this) {
                case LIMITS:
                    return (0..<count).collect {
                        resourceLimit(kind: ResourceKind.INPUT, unit: ResourceUnit.TOKENS, scope: scopeAt(it))
                    }
                case PHYSICAL:
                    def topology = topologyBuilder().build()
                    return (0..<count).collect { new PhysicalResourceConstraint(scopeAt(it), topology) }
            }
            throw new AssertionError(this)
        }

        private static CapabilityScope scopeAt(int index) {
            def route = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('kite-route-' + index))
            new CapabilityScope(route, Optional.empty())
        }
    }

    def "owns #collection constraints at their item limit"() {
        given:
        def bounds = withItems(cap)
        def source = new ArrayList<>(supplied)

        when:
        def resources = builderWith(collection, source, construction, bounds).build()
        source.clear()

        then:
        verifyAll {
            resources.limits().size() == expectedLimits.size()
            expectedLimits.withIndex().every { value, index -> resources.limits()[index] == value }
            resources.physical().size() == expectedPhysical.size()
            expectedPhysical.withIndex().every { value, index -> resources.physical()[index] == value }
        }

        where:
        [[construction, cap], [collection, limitCount, physicalCount]] << [
            [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2],
             [ConstructionEntryPoint.CONFIGURED, 1_025]],
            [[ConstraintCollection.LIMITS, 1, 0], [ConstraintCollection.PHYSICAL, 0, 1]]
        ].combinations()
        supplied = collection.entries(cap)
        expectedLimits = ConstraintCollection.LIMITS.entries(limitCount * cap)
        expectedPhysical = ConstraintCollection.PHYSICAL.entries(physicalCount * cap)
    }

    def "rejects the first #collection constraint over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def source = unreadableList(cap + 1)
        def builder = builderWith(collection, source, construction, bounds)

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'

        where:
        [[construction, cap], collection] << [[[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]], ConstraintCollection.values().toList()].combinations()
    }

    def "building resource constraints retains the supplied limit"() {
        given:
        def limit = resourceLimit()
        def builder = ResourceConstraints.builder().limits([limit]).physical([])

        when:
        def first = builder.build()

        then:
        first.limits() == [limit]
    }

    def "a spent builder refuses a second build"() {
        given:
        def limit = resourceLimit()
        def builder = spentBuilder(ResourceConstraints.builder().limits([limit]).physical([]))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static ResourceConstraints.Builder builderWith(ConstraintCollection collection, List<?> source,
                                                            ConstructionEntryPoint construction, ConstructionBounds bounds) {
        def builder = construction.invoke({ ResourceConstraints.builder() }, { ResourceConstraints.builder(bounds) })
        collection.set(builder, source)
    }
}
