package org.libprunus.ai.outcome

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE_NUMBER
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class AnswerSpec extends Specification {

    def "vectors own the ordered vectors and preserve the positive effective dimension"() {
        when:
        def first = new EmbeddingVector([1.25d, -2.0d] as double[], 2)
        def second = new EmbeddingVector([0.0d, 4.75d] as double[], 2)
        def source = [first, second]
        def answer = new Answer.Vectors(source, 2)
        source.clear()

        then:
        answer.dimension() == 2
        answer.vectors() == [first, second]
    }

    def "vector result refuses #description"() {
        given:

        when:
        new Answer.Vectors(vectors, dimension)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        description                     | vectors | dimension || message
        'empty vectors'                 | []        | 2 || 'Embedding vectors and a positive dimension are required'
        'a nonpositive dimension'       | []        | 0 || 'Embedding vectors and a positive dimension are required'
        'a dimension mismatch'         | [new EmbeddingVector([1d, 2d] as double[], 2)] | 3 || 'Embedding vectors must match the effective dimension'
    }

    def "ranking owns document order and canonicalizes document scores"() {
        given:
        def log = new RefusalLogCapture(Answer.packageName)
        def documents = [new RankedDocument(2, new BigDecimal('1.2300')), new RankedDocument(0, new BigDecimal('0.00'))]

        when:
        def rank = new Answer.Ranking(documents)
        documents.reverse(true)

        then:
        rank.documents()*.index() == [2, 0]
        rank.documents()*.score()*.toPlainString() == ['1.23', '0']
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "a ranked document refuses a negative source index"() {
        given:

        when:
        new RankedDocument(-1, new BigDecimal('1.2300'))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Rank index must be nonnegative'
    }

    def "answer vectors refuse #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(Answer.packageName)
        def vector = new EmbeddingVector([PROBE_NUMBER as double] as double[], 1)

        when:
        new Answer.Vectors(Collections.nCopies(count, vector), dimension)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), subject, PROBE_NUMBER.toString())

        cleanup:
        log?.close()

        where:
        scenario             | count | dimension      || message                                                   | rule | subject
        'empty vectors'      | 0     | PROBE_NUMBER  || 'Embedding vectors and a positive dimension are required' | RefusalRule.REQUIRED | 'embedding dimension'
        'invalid dimension'  | 1     | -PROBE_NUMBER || 'Embedding vectors and a positive dimension are required' | RefusalRule.CONSTRAINT | 'embedding dimension'
        'dimension mismatch' | 1     | PROBE_NUMBER  || 'Embedding vectors must match the effective dimension'    | RefusalRule.CONSTRAINT | 'embedding dimension'
        'too many vectors'   | 1_025 | 1              || 'Collection exceeds the construction item limit'          | RefusalRule.LIMIT_EXCEEDED | 'embedding vector count'
    }

    def "answer vectors accept the matching dimension without a refusal event"() {
        given:
        def log = new RefusalLogCapture(Answer.packageName)
        def vector = new EmbeddingVector([PROBE_NUMBER as double] as double[], 1)

        when:
        def answer = new Answer.Vectors([vector], 1)

        then:
        answer.vectors() == [vector]
        answer.dimension() == 1
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "ranking refuses an oversized collection with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(Answer.packageName)
        def document = new RankedDocument(PROBE_NUMBER, BigDecimal.ONE)

        when:
        new Answer.Ranking(Collections.nCopies(1_025, document))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'ranked document count', PROBE_NUMBER.toString())

        cleanup:
        log?.close()
    }

    def "#variant retains the inclusive #cap item cap"() {
        given:
        def bounds = withItems(cap)
        def values = Collections.nCopies(cap, entry)

        when:
        def answer = variant.create(values, construction, bounds)
        def retained = variant.retained(answer)
        def retainedCount = retained.size()
        def first = retained[0]
        def beforeBoundary = retained[cap - 2]
        def last = retained[cap - 1]

        then:
        verifyAll {
            retainedCount == cap
            first == entry
            beforeBoundary == entry
            last == entry
        }

        where:
        [[variant, entry], [construction, cap]] << [
            [[Variant.VECTORS, new EmbeddingVector([1d] as double[], 1)],
             [Variant.DOCUMENTS, new RankedDocument(0, BigDecimal.ONE)]],
            [[ConstructionEntryPoint.DEFAULT, 1_024], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
        ].combinations()
    }

    def "#variant refuses the first item over #cap before traversal and logs once"() {
        given:
        def bounds = withItems(cap)
        def values = unreadableList(cap + 1)
        def log = new RefusalLogCapture(Answer.packageName)

        when:
        variant.create(values, construction, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), subject)

        cleanup:
        log?.close()

        where:
        [[variant, subject], [construction, cap]] << [
            [[Variant.VECTORS, 'embedding vector count'], [Variant.DOCUMENTS, 'ranked document count']],
            [[ConstructionEntryPoint.DEFAULT, 1_024], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
        ].combinations()
    }

    private enum Variant {
        VECTORS, DOCUMENTS

        Answer create(List values, ConstructionEntryPoint construction, ConstructionBounds bounds) {
            switch (this) {
                case VECTORS:
                    return construction.invoke({ new Answer.Vectors(values, 1) }, { new Answer.Vectors(values, 1, bounds) })
                case DOCUMENTS:
                    return construction.invoke({ new Answer.Ranking(values) }, { new Answer.Ranking(values, bounds) })
            }
            throw new AssertionError(this)
        }

        List retained(Answer answer) {
            switch (this) {
                case VECTORS: return answer.vectors()
                case DOCUMENTS: return answer.documents()
            }
            throw new AssertionError(this)
        }
    }

    def "ranking answer equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = new Answer.Ranking([new RankedDocument(0, 2.0), new RankedDocument(1, 1.0)])
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> new Answer.Ranking([new RankedDocument(0, 2.0), new RankedDocument(1, 1.0)], bounds)
            case Difference.DOCUMENT_ORDER -> new Answer.Ranking(original.documents().reverse(), bounds)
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
        Difference.DOCUMENT_ORDER || false
        Difference.ABSENT || false
    }

    def "vector answer equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = new Answer.Vectors([new EmbeddingVector([1.0d, 2.0d] as double[], 2)], 2)
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> new Answer.Vectors([new EmbeddingVector([1.0d, 2.0d] as double[], 2)], 2, bounds)
            case Difference.VECTOR_VALUES -> new Answer.Vectors([new EmbeddingVector([1.0d, 3.0d] as double[], 2)], 2, bounds)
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
        Difference.VECTOR_VALUES || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        DOCUMENT_ORDER,
        ABSENT,
        VECTOR_VALUES
    }
    def "rendering text and its executed answer omits the answer payload"() {
        given:
        def marker = 'private kite inventory'
        def answer = new Answer.Text(marker)
        def candidate = new ExecutedAnswer.Candidate(answer)

        when:
        def rendered = [answer.toString(), candidate.toString()]

        then:
        rendered.every { !it.contains(marker) }
    }
}
