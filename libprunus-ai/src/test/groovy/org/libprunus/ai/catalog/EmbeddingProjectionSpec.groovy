package org.libprunus.ai.catalog

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class EmbeddingProjectionSpec extends Specification {
    def "local embedding retains its default dimension, pooling and normalization"() {
        given:
        def projection = new EmbeddingProjection.Local(Pooling.MEAN, VectorNormalization.L2)

        when:
        def capability = new EmbeddingCapability(8, Set.of(4, 8), projection)

        then:
        capability.defaultDimension() == 8
        capability.projection().pooling() == Pooling.MEAN
        capability.projection().normalization() == VectorNormalization.L2
    }

    def "local embedding refuses a missing #subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new EmbeddingProjection.Local(pooling, normalization)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        pooling      | normalization          || subject                | message
        null         | VectorNormalization.L2 || 'embedding pooling'    | 'Embedding pooling is required'
        Pooling.MEAN | null                   || 'vector normalization' | 'Vector normalization is required'
    }
}
