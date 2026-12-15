package org.libprunus.ai.clock

import static org.libprunus.ai.admission.fixture.AdmissionTestData.suppliedWindow
import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.MAXIMUM_NANOSECOND_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.NEGATIVE_NANOSECOND
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder

import java.time.Duration
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class RemainingSpec extends Specification {

    def "a supplied window reads the current snapshot including explicitly exhausted start and total budgets"() {
        given:
        def initial = CallWindow.Remaining.builder().total(MAXIMUM_NANOSECOND_DURATION).build()
        def exhausted = CallWindow.Remaining.builder().total(Duration.ZERO).start(Duration.ZERO).build()
        def supplied = initial
        def window = suppliedWindow { supplied }

        when:
        def before = window.remaining()
        supplied = exhausted
        def after = window.remaining()

        then:
        verifyAll {
            before.total() == MAXIMUM_NANOSECOND_DURATION
            before.start().isEmpty()
            after.total() == Duration.ZERO
            after.start() == Optional.of(Duration.ZERO)
        }
    }

    def "the #field setter refuses #scenario while preserving both previous values"() {
        given:
        def total = MAXIMUM_NANOSECOND_DURATION
        def start = total.minusNanos(1)
        def builder = CallWindow.Remaining.builder().total(total).start(start)

        def log = new RefusalLogCapture()

        when:
        field.set(builder, invalid)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(rule.label(), subject)
        builder.total == total
        builder.start == Optional.of(start)

        cleanup:
        log?.close()

        where:
        field       | scenario   | invalid                    || rule                         | subject          | message
        Field.TOTAL | 'negative' | NEGATIVE_NANOSECOND        || RefusalRule.NONNEGATIVE      | 'total duration' | 'Duration must be nonnegative'
        Field.TOTAL | 'overflow' | FIRST_OVERFLOWING_DURATION || RefusalRule.NANOSECOND_RANGE | 'total duration' | 'Duration exceeds the nanosecond range'
        Field.TOTAL | 'null'     | null                       || RefusalRule.REQUIRED         | 'total duration' | 'Total duration is required'
        Field.START | 'negative' | NEGATIVE_NANOSECOND        || RefusalRule.NONNEGATIVE      | 'start duration' | 'Duration must be nonnegative'
        Field.START | 'overflow' | FIRST_OVERFLOWING_DURATION || RefusalRule.NANOSECOND_RANGE | 'start duration' | 'Duration exceeds the nanosecond range'
        Field.START | 'null'     | null                       || RefusalRule.REQUIRED         | 'start duration' | 'Start duration is required'
    }

    def "a start budget alone refuses a snapshot with one required-total event"() {
        given:
        def builder = CallWindow.Remaining.builder().start(Duration.ZERO)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Total duration is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'total duration')

        cleanup:
        log?.close()
    }

    def "a builder spent on a missing total refuses reuse even after a total is supplied"() {
        given:
        def builder = CallWindow.Remaining.builder().start(Duration.ZERO)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def first = thrown(IllegalArgumentException)
        first.message == 'Total duration is required'

        when:
        builder.total(Duration.ZERO).build()

        then:
        def spent = thrown(IllegalStateException)
        spent.message == 'The builder has already been used'
        log.assertEvents([[RefusalRule.REQUIRED.label(), 'total duration'],
            [RefusalRule.BUILDER_LIFECYCLE.label(), 'call window']])

        cleanup:
        log?.close()
    }

    def "a zero total budget builds a snapshot with no start budget"() {
        given:
        def builder = CallWindow.Remaining.builder().total(Duration.ZERO)

        when:
        def remaining = builder.build()

        then:
        verifyAll {
            remaining.total() == Duration.ZERO
            remaining.start().isEmpty()
        }
    }

    def "reusing a builder spent on a zero total budget is refused"() {
        given:
        def builder = spentBuilder(CallWindow.Remaining.builder().total(Duration.ZERO))

        when:
        builder.build()

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'The builder has already been used'
    }

    private enum Field {
        TOTAL, START

        void set(CallWindow.Remaining.Builder builder, Duration duration) {
            switch (this) {
                case TOTAL:
                    builder.total(duration)
                    return
                case START:
                    builder.start(duration)
                    return
            }
            throw new AssertionError(this)
        }
    }
}
