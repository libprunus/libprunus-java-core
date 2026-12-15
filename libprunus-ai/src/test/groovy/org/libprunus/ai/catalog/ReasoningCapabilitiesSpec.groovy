package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.protectedBlockBuilder
import static org.libprunus.ai.catalog.fixture.CatalogTestData.reasoningBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import spock.lang.Specification

class ReasoningCapabilitiesSpec extends Specification {
    def "owns protected block declarations in order at their item limit"() {
        given:
        def bounds = withItems(cap)
        def original = blocks(cap)
        def expected = List.copyOf(original)

        when:
        def capabilities = reasoningBuilder(original, construction, bounds).build()
        original.clear()

        then:
        capabilities.protectedBlocks().size() == expected.size()
        expected.withIndex().every { value, index -> capabilities.protectedBlocks()[index] == value }


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "rejects the first protected block over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def original = unreadableList(cap + 1)

        when:
        reasoningBuilder(original, construction, bounds).build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "building reasoning capabilities without declarations preserves an empty list"() {
        given:
        def builder = reasoningBuilder()

        when:
        def first = builder.build()

        then:
        first.protectedBlocks().isEmpty()
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(reasoningBuilder())

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static List<ProtectedBlockConstraint> blocks(int count) {
        def scopes = Set.of(new CapabilityScope(SINGLE, Optional.of(InvocationKind.CONTINUATION)))
        (0..<count).collect { protectedBlockBuilder('thinking-' + it).scopes(scopes).build() }
    }
}
