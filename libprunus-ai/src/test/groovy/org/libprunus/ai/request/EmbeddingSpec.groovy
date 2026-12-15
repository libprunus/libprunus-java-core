package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.request.fixture.RequestTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_HIGH_SURROGATE
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_LOW_SURROGATE
import static org.libprunus.ai.request.fixture.RequestTestData.WIRE_TEXT
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import spock.lang.Specification

class EmbeddingSpec extends Specification {
    def "owns embedding inputs in their original order at the item limit"() {
        given:
        def bounds = withItems(cap)
        def inputs = (1..cap).collect { 'input-' + it }
        def expected = List.copyOf(inputs)

        when:
        def embedding = construction.invoke({ new Embedding(inputs, Optional.of(dimension)) }, { new Embedding(inputs, Optional.of(dimension), bounds) })
        inputs.clear()

        then:
        verifyAll {
            embedding.inputs().size() == cap
            (0..<cap).every { embedding.inputs()[it] == expected[it] }
            embedding.requestedDimension() == Optional.of(dimension)
        }

        where:
        [[construction, cap], dimension] << [[[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, MAXIMUM_ITEMS + 1]], [1, Integer.MAX_VALUE]].combinations()
    }

    def "rejects removal from the embedding input list at the item limit"() {
        given:
        def inputs = (1..MAXIMUM_ITEMS).collect { 'input-' + it }
        def embedding = new Embedding(inputs, Optional.of(dimension))

        when:
        embedding.inputs().remove(0)

        then:
        thrown(UnsupportedOperationException)
        embedding.inputs().size() == MAXIMUM_ITEMS
        embedding.inputs() == inputs

        where:
        dimension << [1, Integer.MAX_VALUE]
    }

    def "preserves embedding inputs containing a supplementary character and line ending"() {
        given:
        def inputs = ['Kite inventory', WIRE_TEXT]

        when:
        def embedding = new Embedding(inputs, Optional.empty())

        then:
        embedding.inputs() == inputs
    }

    def "rejects an unpaired surrogate in a subsequent embedding input"() {
        given:
        def inputs = ['Kite inventory', 'Sail ' + surrogate]

        when:
        new Embedding(inputs, Optional.empty())

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Text contains an unpaired surrogate'
        inputs == ['Kite inventory', 'Sail ' + surrogate]

        where:
        surrogate << [UNPAIRED_HIGH_SURROGATE, UNPAIRED_LOW_SURROGATE]
    }

    def "rejects embedding with #invalid"() {
        given:
        def inputs = Collections.nCopies(count, 'kite')

        when:
        new Embedding(inputs, dimension)

        then:
        def refusal = thrown(exception)
        refusal.message == message

        where:
        invalid                    | count             | dimension        || exception | message
        'no inputs'                | 0                 | Optional.empty() || IllegalArgumentException | 'At least one embedding input is required'
        'a zero dimension'         | 1                 | Optional.of(0)   || IllegalArgumentException | 'Requested embedding dimension must be positive'
        'a negative dimension'     | 1                 | Optional.of(-1)  || IllegalArgumentException | 'Requested embedding dimension must be positive'
    }

    def "rejects the first embedding input over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def inputs = unreadableList(cap + 1)

        when:
        construction.invoke({ new Embedding(inputs, Optional.empty()) }, { new Embedding(inputs, Optional.empty(), bounds) })

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, MAXIMUM_ITEMS + 1]]
    }

    def "embedding equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = new Embedding(['north', 'south'], Optional.of(4))
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> new Embedding(['north', 'south'], Optional.of(4), bounds)
            case Difference.INPUT_ORDER -> new Embedding(['south', 'north'], Optional.of(4), bounds)
            case Difference.REQUESTED_DIMENSION -> new Embedding(['north', 'south'], Optional.empty(), bounds)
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
        Difference.INPUT_ORDER || false
        Difference.REQUESTED_DIMENSION || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        INPUT_ORDER,
        REQUESTED_DIMENSION,
        ABSENT
    }
    def "rendering an embedding request omits its input text"() {
        given:
        def input = 'private kite inventory'
        def request = new Embedding([input], Optional.empty())

        when:
        def rendered = request.toString()

        then:
        !rendered.contains(input)
    }
}
