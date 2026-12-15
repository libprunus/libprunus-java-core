package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.protectedBlockBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableSet

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.identity.ProtocolId
import spock.lang.Specification

class ProtectedBlockConstraintSpec extends Specification {
    def "owns distinct protected block scopes at the item limit"() {
        given:
        def bounds = withItems(cap)
        def original = scopes(cap)
        def expected = Set.copyOf(original)

        when:
        def constraint = protectedBlockBuilder('thinking', construction, bounds).scopes(original).build()
        original.clear()

        then:
        constraint.scopes().size() == expected.size()
        constraint.scopes().every { expected.contains(it) }


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "rejects the first protected block scope over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def original = unreadableSet(cap + 1)

        when:
        protectedBlockBuilder('thinking', construction, bounds).scopes(original).build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "building a protected block retains its position path"() {
        given:
        def builder = protectedBlockBuilder('thinking').scopes(Set.of())

        when:
        def first = builder.build()

        then:
        first.position().path() == 'thinking'
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(protectedBlockBuilder('thinking').scopes(Set.of()))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static Set<CapabilityScope> scopes(int count) {
        (0..<count).collect {
            def route = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('kite-route-' + it))
            new CapabilityScope(route, Optional.of(InvocationKind.CONTINUATION))
        }.toSet()
    }

    def "protected block constraint equality compares #scenario by value"() {
        given:
        def original = comparisonBlock([:])
        def compared = changes?.with { row -> comparisonBlock(row) }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'kind' | [kind: ProtectedBlockKind.REDACTED_THINKING] || false
        'position' | [position: new ProtocolBlockPosition(new ProtocolId('kite-protocol'), 'reasoning')] || false
        'scopes' | [scopes: scopes(1)] || false
        'required' | [required: false] || false
        'content' | [content: Preservation.NOT_APPLICABLE] || false
        'signature' | [signature: Preservation.NOT_APPLICABLE] || false
        'null' | null || false
    }

    private static ProtectedBlockConstraint comparisonBlock(Map changes) {
        def builder = protectedBlockBuilder('thinking').scopes(Set.of())
        changes.each { field, value -> builder."$field"(value) }
        builder.build()
    }
}
