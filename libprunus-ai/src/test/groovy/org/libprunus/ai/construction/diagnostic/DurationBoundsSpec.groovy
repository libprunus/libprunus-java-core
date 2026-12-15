package org.libprunus.ai.construction.diagnostic

import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.MAXIMUM_NANOSECOND_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.NEGATIVE_NANOSECOND
import static org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum.NONNEGATIVE
import static org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum.POSITIVE

import java.time.Duration
import org.libprunus.ai.construction.Validation
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class DurationBoundsSpec extends Specification {
    private static final DurationBounds.DurationDiagnostic WINDOW_DELAY = DurationBounds.DurationDiagnostic.forField('window delay')

    def "the #minimum guard returns #duration unchanged without a refusal"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        def accepted = DurationBounds.requireDurationInNanos(duration, 'window delay', minimum, WINDOW_DELAY)

        then:
        verifyAll {
            accepted == duration
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        minimum     | duration
        POSITIVE    | Duration.ofNanos(1)
        POSITIVE    | MAXIMUM_NANOSECOND_DURATION
        NONNEGATIVE | Duration.ZERO
        NONNEGATIVE | Duration.ofNanos(1)
        NONNEGATIVE | MAXIMUM_NANOSECOND_DURATION
    }

    def "the #minimum guard classifies #scenario with #rule"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        DurationBounds.requireDurationInNanos(duration, 'window delay', minimum, WINDOW_DELAY)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            log.assertRefusal(rule.label(), 'window delay')
        }

        cleanup:
        log?.close()

        where:
        minimum     | scenario            | duration                   || message                                     | rule
        POSITIVE    | 'a missing value'   | null                       || 'Window delay is required'                  | RefusalRule.REQUIRED
        NONNEGATIVE | 'a missing value'   | null                       || 'Window delay is required'                  | RefusalRule.REQUIRED
        POSITIVE    | 'a negative value'  | NEGATIVE_NANOSECOND        || 'Window delay must be positive'             | RefusalRule.POSITIVE
        POSITIVE    | 'the first overflow'| FIRST_OVERFLOWING_DURATION || 'Window delay exceeds the nanosecond range' | RefusalRule.NANOSECOND_RANGE
        NONNEGATIVE | 'the first overflow'| FIRST_OVERFLOWING_DURATION || 'Window delay exceeds the nanosecond range' | RefusalRule.NANOSECOND_RANGE
    }

    def "#entry uses the common diagnostic for #rule"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        entry.rejectSign(nanos)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            log.assertRefusal(rule.label(), 'window delay')
        }

        cleanup:
        log?.close()

        where:
        entry                               | nanos || message                            | rule
        SignEntry.POSITIVE_DURATION         | 0L    || 'Window delay must be positive'    | RefusalRule.POSITIVE
        SignEntry.POSITIVE_NUMBER           | 0L    || 'Window delay must be positive'    | RefusalRule.POSITIVE
        SignEntry.NONNEGATIVE_DURATION      | -1L   || 'Window delay must be nonnegative' | RefusalRule.NONNEGATIVE
        SignEntry.NONNEGATIVE_NUMBER        | -1L   || 'Window delay must be nonnegative' | RefusalRule.NONNEGATIVE
    }

    private enum SignEntry {
        POSITIVE_DURATION, POSITIVE_NUMBER, NONNEGATIVE_DURATION, NONNEGATIVE_NUMBER

        void rejectSign(long nanos) {
            switch (this) {
                case POSITIVE_DURATION:
                    DurationBounds.requireDurationInNanos(Duration.ofNanos(nanos), 'window delay', POSITIVE, WINDOW_DELAY)
                    return
                case POSITIVE_NUMBER:
                    Validation.DEFAULT.requirePositive(nanos, 'window delay')
                    return
                case NONNEGATIVE_DURATION:
                    DurationBounds.requireDurationInNanos(Duration.ofNanos(nanos), 'window delay', NONNEGATIVE, WINDOW_DELAY)
                    return
                case NONNEGATIVE_NUMBER:
                    Validation.DEFAULT.requireNonnegative(BigDecimal.valueOf(nanos), 'window delay', BigDecimal.ZERO)
                    return
            }
            throw new AssertionError(this)
        }
    }
}
