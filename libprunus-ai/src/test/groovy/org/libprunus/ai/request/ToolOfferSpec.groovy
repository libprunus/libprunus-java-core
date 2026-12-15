package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.request.fixture.RequestTestData.DIGEST_BYTES
import static org.libprunus.ai.request.fixture.RequestTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.request.fixture.RequestTestData.boundedOfferedTools
import static org.libprunus.ai.request.fixture.RequestTestData.offeredTools
import static org.libprunus.ai.request.fixture.RequestTestData.toolBuilder
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ToolOfferSpec extends Specification {
    def "the offered tool choice requires a selection mode"() {
        given:
        def log = new RefusalLogCapture()

        when:
        offeredTools(selection: null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Tool selection mode is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'tool selection mode')

        cleanup:
        log?.close()
    }

    def "tool selection logs a missing tool without changing its input list"() {
        given:
        def supplied = [null]
        def log = new RefusalLogCapture()

        when:
        offeredTools(tools: supplied)

        then:
        thrown(NullPointerException)
        log.assertRefusal(RefusalRule.REQUIRED_ENTRY_MISSING.label(), 'offered tools')
        supplied == [null]

        cleanup:
        log?.close()
    }

    def "owns the offered tool list at its item limit"() {
        given:
        def bounds = withItems(cap)
        def supplied = tools(cap)
        def first = supplied.first().reference()
        def last = supplied.last().reference()

        when:
        def offer = construction.invoke(
            { offeredTools(tools: supplied, selection: ToolSelectionMode.PARALLEL) },
            { boundedOfferedTools([tools: supplied, selection: ToolSelectionMode.PARALLEL], bounds) })
        supplied.clear()

        then:
        verifyAll {
            offer.tools().size() == cap
            offer.tools().first().reference() == first
            offer.tools().last().reference() == last
            offer.selection() == ToolSelectionMode.PARALLEL
        }


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, MAXIMUM_ITEMS + 1]]
    }

    def "rejects clearing the offered tools at the item limit"() {
        given:
        def supplied = tools(MAXIMUM_ITEMS)
        def offer = offeredTools(tools: supplied, selection: ToolSelectionMode.PARALLEL)

        when:
        offer.tools().clear()

        then:
        thrown(UnsupportedOperationException)
        offer.tools().size() == MAXIMUM_ITEMS
        offer.tools()*.reference() == supplied*.reference()
    }

    def "rejects the first offered tool over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def supplied = unreadableList(cap + 1)

        when:
        construction.invoke(
            { offeredTools(tools: supplied, selection: ToolSelectionMode.PARALLEL) },
            { boundedOfferedTools([tools: supplied, selection: ToolSelectionMode.PARALLEL], bounds) })

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, MAXIMUM_ITEMS + 1]]
    }

    private static List<FunctionTool> tools(int count) {
        def hash = Bytes.copyOf(new byte[DIGEST_BYTES])
        (0..<count).collect { toolBuilder(reference: new ToolReference('read-kite-' + it, hash)).build() }
    }

    def "tool offer equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = offeredTools(tools: tools(2))
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> boundedOfferedTools([tools: tools(2)], bounds)
            case Difference.TOOL_ORDER -> boundedOfferedTools([tools: original.tools().reverse()], bounds)
            case Difference.SELECTION_MODE -> boundedOfferedTools([tools: original.tools(), selection: ToolSelectionMode.PARALLEL], bounds)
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
        Difference.TOOL_ORDER || false
        Difference.SELECTION_MODE || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        TOOL_ORDER,
        SELECTION_MODE,
        ABSENT
    }
}
