package org.libprunus.ai.client

import spock.lang.Specification

class EffectiveShapeSpec extends Specification {
    def 'a persisted rank result width cannot exceed the authenticated input or describe an empty answer'() {
        given:
        def original = new EffectiveShape.Reranking(2, 2)
        def shapes = [original]

        when:
        shapes.add(new EffectiveShape.Reranking(2, limit))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Ranking limit must fit the input'
        shapes == [original]

        where:
        limit << [0, 3]
    }
}
