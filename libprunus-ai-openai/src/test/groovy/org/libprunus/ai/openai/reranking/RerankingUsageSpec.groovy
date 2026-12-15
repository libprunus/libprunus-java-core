package org.libprunus.ai.openai.reranking

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import org.libprunus.ai.usage.QuantitySource
import org.libprunus.ai.usage.UsageIssue
import org.libprunus.ai.wire.JsonRecordReader
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class RerankingUsageSpec extends Specification {
    def 'only verified prompt counts are reported and malformed aliases preserve unrelated usage dimensions'() {
        given:
        def wire = Bytes.copyOf(body.getBytes(UTF_8))
        def reader = JsonRecordReader.open(ReceptionLimits.builder().records(1).recordBytes(wire.size()).build())

        when:
        def result = reader.read(wire) { cursor ->
            cursor.next()
            def usage = new RerankingUsage(PROFILE)
            usage.read(cursor)
            usage.normalize()
        }.value()

        then:
        verifyAll {
            result.checks()*.issue() == (issue == null ? [] : [issue])
            result.quantity(Dimension.TOTAL_INPUT) == (count == null ? new Quantity.Unreported() :
                new Quantity.Reported(count, QuantitySource.PROVIDER_FIELD))
            result.quantity(Dimension.OUTPUT) instanceof Quantity.NotApplicable
        }

        where:
        body                                             || count | issue
        '{"prompt_tokens":2,"total_tokens":2,"extra":9}' || 2L    | null
        '{"prompt_tokens":2,"total_tokens":3}'           || null  | UsageIssue.USAGE_PARTITION_CONFLICT
        '{"prompt_tokens":2,"total_tokens":null}'        || 2L    | null
        '{"prompt_tokens":null,"total_tokens":2}'        || null  | null
        '{"prompt_tokens":false}'                        || null  | UsageIssue.COUNT_INVALID
        '{"prompt_tokens":-1,"total_tokens":2}'          || null  | UsageIssue.COUNT_INVALID
        '{"prompt_tokens":2,"total_tokens":-1}'          || null  | UsageIssue.COUNT_INVALID
        'null'                                           || null  | null
        '[]'                                             || null  | UsageIssue.COUNT_INVALID
    }
}
