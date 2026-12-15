package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableSet

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import spock.lang.Specification

class EmbeddingCapabilitySpec extends Specification {
    def "retains effective dimensions and owns the requested set at its item limit"() {
        given:
        def bounds = withItems(cap)
        def supplied = new LinkedHashSet<>(1..(cap - 1))
        supplied.add(Integer.MAX_VALUE)
        def expected = Set.copyOf(supplied)
        def projection = new EmbeddingProjection.Remote()

        when:
        def capability = construction.invoke({ new EmbeddingCapability(dimension, supplied, projection) }, { new EmbeddingCapability(dimension, supplied, projection, bounds) })
        supplied.clear()

        then:
        verifyAll {
            capability.defaultDimension() == dimension
            capability.requestedDimensions().size() == expected.size()
            capability.requestedDimensions().every { expected.contains(it) }
            capability.projection() == projection
        }

        where:
        [[construction, cap], dimension] << [[[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]], [1, Integer.MAX_VALUE]].combinations()
    }

    def "rejects #invalid"() {
        given:
        def projection = new EmbeddingProjection.Remote()

        when:
        new EmbeddingCapability(dimension, requested, projection)

        then:
        def refusal = thrown(exception)
        refusal.message == diagnostic

        where:
        invalid                    | dimension | requested    || exception                | diagnostic
        'zero default dimension'   | 0         | Set.of(1)    || IllegalArgumentException | 'Default embedding dimension must be positive'
        'zero requested dimension' | 1         | Set.of(0, 1) || IllegalArgumentException | 'Requested embedding dimension must be positive'
    }

    def "rejects the first requested dimension over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def dimensions = unreadableSet(cap + 1)

        when:
        def projection = new EmbeddingProjection.Remote()
        construction.invoke({ new EmbeddingCapability(1, dimensions, projection) }, { new EmbeddingCapability(1, dimensions, projection, bounds) })

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "embedding capability equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = new EmbeddingCapability(4, Set.of(4, 8), new EmbeddingProjection.Remote())
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> new EmbeddingCapability(4, Set.of(8, 4), new EmbeddingProjection.Remote(), bounds)
            case Difference.DEFAULT_DIMENSION -> new EmbeddingCapability(8, original.requestedDimensions(), original.projection(), bounds)
            case Difference.REQUESTED_DIMENSIONS -> new EmbeddingCapability(4, Set.of(4, 16), original.projection(), bounds)
            case Difference.PROJECTION -> new EmbeddingCapability(4, original.requestedDimensions(), new EmbeddingProjection.Local(Pooling.MEAN, VectorNormalization.L2), bounds)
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
        Difference.DEFAULT_DIMENSION || false
        Difference.REQUESTED_DIMENSIONS || false
        Difference.PROJECTION || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        DEFAULT_DIMENSION,
        REQUESTED_DIMENSIONS,
        PROJECTION,
        ABSENT
    }
}
