package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.request.fixture.RequestTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_HIGH_SURROGATE
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_LOW_SURROGATE
import static org.libprunus.ai.request.fixture.RequestTestData.WIRE_TEXT
import static org.libprunus.ai.request.fixture.RequestTestData.reranking
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import spock.lang.Specification

class RerankingSpec extends Specification {
    def "owns reranking documents in their original order and accepts #limit results"() {
        given:
        def bounds = withItems(cap)
        def documents = (1..cap).collect { 'document-' + it }
        def expected = List.copyOf(documents)

        when:
        def ranking = reranking([documents: documents, limit: limit], construction, bounds)
        documents.reverse(true)

        then:
        verifyAll {
            ranking.documents().size() == cap
            (0..<cap).every { ranking.documents()[it] == expected[it] }
            ranking.resultLimit() == limit
        }

        where:
        construction                    | cap           | limit
        ConstructionEntryPoint.DEFAULT | MAXIMUM_ITEMS | 1
        ConstructionEntryPoint.DEFAULT | MAXIMUM_ITEMS | MAXIMUM_ITEMS
        ConstructionEntryPoint.CONFIGURED | 2          | 1
        ConstructionEntryPoint.CONFIGURED | 2          | 2
        ConstructionEntryPoint.CONFIGURED | MAXIMUM_ITEMS + 1      | 1
        ConstructionEntryPoint.CONFIGURED | MAXIMUM_ITEMS + 1      | MAXIMUM_ITEMS + 1
    }

    def "rejects clearing the reranking documents when requesting #limit results"() {
        given:
        def documents = (1..MAXIMUM_ITEMS).collect { 'document-' + it }
        def ranking = reranking(documents: documents, limit: limit)

        when:
        ranking.documents().clear()

        then:
        thrown(UnsupportedOperationException)
        ranking.documents().size() == MAXIMUM_ITEMS
        ranking.documents() == documents

        where:
        limit << [1, MAXIMUM_ITEMS]
    }

    def "preserves reranking query and document text containing supplementary characters"() {
        given:
        def documents = ['Kite inventory', 'Sail 🧵\r\n']

        when:
        def ranking = reranking(query: WIRE_TEXT, documents: documents)

        then:
        verifyAll {
            ranking.query() == WIRE_TEXT
            ranking.documents() == documents
        }
    }

    def "rejects an unpaired surrogate in the reranking #field"() {
        given:
        def inputs = List.copyOf(documents)

        when:
        reranking(query: query, documents: inputs)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Text contains an unpaired surrogate'

        where:
        field      | query                               | documents
        'query'    | 'Kite ' + UNPAIRED_HIGH_SURROGATE     | ['Kite inventory']
        'query'    | 'Kite ' + UNPAIRED_LOW_SURROGATE      | ['Kite inventory']
        'document' | 'Kite inventory'                    | ['Inventory', 'Sail ' + UNPAIRED_HIGH_SURROGATE]
        'document' | 'Kite inventory'                    | ['Inventory', 'Sail ' + UNPAIRED_LOW_SURROGATE]
    }

    def "refuses an empty document list and leaves the caller list empty"() {
        given:
        def documents = []

        when:
        reranking(documents: documents)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'At least one reranking document is required'
        documents.isEmpty()
    }

    def "rejects reranking with #invalid"() {
        given:
        def documents = (0..<count).collect { 'document-' + it }

        when:
        reranking(documents: documents, limit: limit)

        then:
        def refusal = thrown(exception)
        refusal.message == 'Reranking result limit must be positive and within the document count'

        where:
        invalid                  | count             | limit             || exception
        'a zero result limit'    | 1                 | 0                 || IllegalArgumentException
        'more results than docs' | MAXIMUM_ITEMS     | MAXIMUM_ITEMS + 1 || IllegalArgumentException
    }

    def "rejects the first reranking document over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def documents = unreadableList(cap + 1)

        when:
        reranking([documents: documents], construction, bounds)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, MAXIMUM_ITEMS + 1]]
    }

    def "reranking equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = reranking(query: 'heading', limit: 2)
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> reranking([query: 'heading', limit: 2], ConstructionEntryPoint.CONFIGURED, bounds)
            case Difference.QUERY -> reranking([query: 'caption', documents: original.documents(), limit: 2], ConstructionEntryPoint.CONFIGURED, bounds)
            case Difference.DOCUMENT_ORDER -> reranking([query: 'heading', documents: ['south', 'north'], limit: 2], ConstructionEntryPoint.CONFIGURED, bounds)
            case Difference.RESULT_LIMIT -> reranking([query: 'heading', documents: original.documents()], ConstructionEntryPoint.CONFIGURED, bounds)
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
        Difference.QUERY || false
        Difference.DOCUMENT_ORDER || false
        Difference.RESULT_LIMIT || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        QUERY,
        DOCUMENT_ORDER,
        RESULT_LIMIT,
        ABSENT
    }
    def "rendering a reranking request omits its query and documents"() {
        given:
        def query = 'private kite lookup'
        def document = 'private kite inventory'
        def request = reranking(query: query, documents: [document])

        when:
        def rendered = request.toString()

        then:
        !rendered.contains(query)
        !rendered.contains(document)
    }
}
