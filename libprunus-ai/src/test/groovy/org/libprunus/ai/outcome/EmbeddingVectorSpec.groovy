package org.libprunus.ai.outcome

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE_NUMBER

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class EmbeddingVectorSpec extends Specification {

    def "embedding vectors compare by their ordered element values and share a hash for equal values"() {
        when:
        def reference = new EmbeddingVector([1.25d, -2.0d] as double[], 2)
        def copy = new EmbeddingVector([1.25d, -2.0d] as double[], 2)
        def reversed = new EmbeddingVector([-2.0d, 1.25d] as double[], 2)
        def shorter = new EmbeddingVector([1.25d] as double[], 1)

        then:
        reference == copy
        reference.hashCode() == copy.hashCode()
        reference != reversed
        reference != shorter
        new Answer.Vectors([reference], 2) == new Answer.Vectors([copy], 2)
    }

    def "embedding vector refuses a dimension above the requested dimension with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(EmbeddingVector.packageName)
        double[] values = [PROBE_NUMBER, -2.0d]

        when:
        new EmbeddingVector(values, 1)

        then:
        def refusal = thrown(IllegalArgumentException)
        values.toList() == [PROBE_NUMBER, -2.0d]
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'embedding dimension', PROBE_NUMBER.toString())
        refusal.message == 'Embedding vector exceeds the requested dimension'

        cleanup:
        log?.close()
    }

    def "embedding vector accepts its requested dimension without a refusal event"() {
        given:
        def log = new RefusalLogCapture(EmbeddingVector.packageName)

        when:
        def vector = new EmbeddingVector([PROBE_NUMBER, -2.0d] as double[], 2)

        then:
        vector.size() == 2
        [vector.at(0), vector.at(1)] == [PROBE_NUMBER, -2.0d]
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "embedding vector owns a copy of finite elements in input order"() {
        given:
        def log = new RefusalLogCapture(EmbeddingVector.packageName)
        double[] values = [1.25d, -2.0d]

        when:
        def vector = new EmbeddingVector(values, 2)
        values[0] = 99.0d

        then:
        vector.size() == 2
        [vector.at(0), vector.at(1)] == [1.25d, -2.0d]
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "embedding vector rejects #description"() {
        when:
        new EmbeddingVector(values as double[], 2)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        description         | values || message
        'empty data'        | [] || 'Embedding values must be nonempty'
        'NaN'               | [1d, Double.NaN] || 'Embedding values must be finite'
        'positive infinity' | [1d, Double.POSITIVE_INFINITY] || 'Embedding values must be finite'
        'negative infinity' | [1d, Double.NEGATIVE_INFINITY] || 'Embedding values must be finite'
    }

    def "embedding vector refuses #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(EmbeddingVector.packageName)

        when:
        new EmbeddingVector(values as double[], 2)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule, 'embedding values', PROBE_NUMBER.toString())

        cleanup:
        log?.close()

        where:
        scenario     | values                      || message                             | rule
        'empty data' | []                          || 'Embedding values must be nonempty' | RefusalRule.NONEMPTY.label()
        'nonfinite'  | [PROBE_NUMBER, Double.NaN] || 'Embedding values must be finite'   | RefusalRule.FINITE.label()
    }
}
