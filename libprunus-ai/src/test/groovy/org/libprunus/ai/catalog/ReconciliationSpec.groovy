package org.libprunus.ai.catalog

import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.MAXIMUM_NANOSECOND_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.NEGATIVE_NANOSECOND

import java.time.Duration
import spock.lang.Specification

class ReconciliationSpec extends Specification {
    def "retains the start event and accepts the positive nanosecond range"() {
        given:
        def start = ReconciliationStart.BATCH_ACCEPTED_COMMIT

        when:
        def reconciliation = new Reconciliation(duration, start)

        then:
        verifyAll {
            reconciliation.duration() == duration
            reconciliation.start() == start
        }

        where:
        duration << [Duration.ofNanos(1), MAXIMUM_NANOSECOND_DURATION]
    }

    def "rejects #invalid without constructing reconciliation"() {
        given:

        when:
        new Reconciliation(duration, ReconciliationStart.SENT_COMMIT)

        then:
        def refusal = thrown(exception)
        refusal.message == message

        where:
        invalid             | duration                   || exception | message
        'a zero duration'   | Duration.ZERO              || IllegalArgumentException | 'Reconciliation duration must be positive'
        'a negative duration' | NEGATIVE_NANOSECOND        || IllegalArgumentException | 'Reconciliation duration must be positive'
        'duration overflow' | FIRST_OVERFLOWING_DURATION || IllegalArgumentException | 'Reconciliation duration exceeds the nanosecond range'
    }
}
