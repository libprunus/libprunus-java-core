package org.libprunus.ai.catalog

import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.MAXIMUM_NANOSECOND_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.NEGATIVE_NANOSECOND

import java.time.Duration
import spock.lang.Specification

class BatchLimitsSpec extends Specification {
    def "preserves batch bounds at either positive range edge"() {
        given:
        BatchLimits limits

        when:
        limits = new BatchLimits(members, window)

        then:
        verifyAll {
            limits.maximumMembers() == members
            limits.resultWindow() == window
        }

        where:
        members           | window
        1                 | Duration.ofNanos(1)
        Integer.MAX_VALUE | MAXIMUM_NANOSECOND_DURATION
    }

    def "rejects #invalid without exposing batch limits"() {
        given:

        when:
        new BatchLimits(members, window)

        then:
        def refusal = thrown(exception)
        refusal.message == message

        where:
        invalid                       | members | window                     || exception | message
        'zero members'                | 0       | Duration.ofNanos(1)         || IllegalArgumentException | 'Maximum batch members must be positive'
        'zero result window'          | 1       | Duration.ZERO               || IllegalArgumentException | 'Batch result window must be positive'
        'negative result window'      | 1       | NEGATIVE_NANOSECOND        || IllegalArgumentException | 'Batch result window must be positive'
        'result window overflows'     | 1       | FIRST_OVERFLOWING_DURATION   || IllegalArgumentException | 'Batch result window exceeds the nanosecond range'
    }
}
