package org.libprunus.ai.clock

import static org.libprunus.ai.admission.fixture.AdmissionTestData.suppliedWindow
import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.MAXIMUM_NANOSECOND_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.NEGATIVE_NANOSECOND

import java.time.Duration
import java.util.function.Supplier
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class CallWindowSpec extends Specification {

    def "the window with total #total nanoseconds and elapsed #elapsed nanoseconds has #expected nanoseconds left"() {
        expect:
        CallWindow.remainingNanoseconds(total, elapsed) == expected

        where:
        total | elapsed || expected
        9L    | 0L      || 9L
        9L    | 2L      || 7L
        9L    | 8L      || 1L
        9L    | 9L      || 0L
        9L    | 10L     || 0L
        9L    | -1L     || 0L
        0L    | 0L      || 0L
    }

    def "starting with a zero total reports exactly no time and no start allowance"() {
        when:
        def remaining = CallWindow.starting(Duration.ZERO).remaining()

        then:
        remaining.total() == Duration.ZERO
        remaining.start().isEmpty()
    }

    def "starting with #total reports a positive remainder that never exceeds the total"() {
        when:
        def remaining = CallWindow.starting(total).remaining()

        then:
        remaining.total() > Duration.ZERO
        remaining.total() <= total
        remaining.start().isEmpty()

        where:
        total << [Duration.ofSeconds(5), MAXIMUM_NANOSECOND_DURATION]
    }

    def "starting with #scenario logs one budget refusal"() {
        given:
        def log = new RefusalLogCapture()

        when:
        CallWindow.starting(input)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule, 'total duration')

        cleanup:
        log?.close()

        where:
        scenario                       | input                      || rule                               | message
        'a null total'                 | null                       || RefusalRule.REQUIRED.label()        | 'Total duration is required'
        'a negative total'             | NEGATIVE_NANOSECOND        || RefusalRule.NONNEGATIVE.label()     | 'Duration must be nonnegative'
        'the first overflowing total' | FIRST_OVERFLOWING_DURATION || RefusalRule.NANOSECOND_RANGE.label() | 'Duration exceeds the nanosecond range'
    }

    def "remaining returns the supplied snapshot and reads the supplier once per call"() {
        given:
        def first = CallWindow.Remaining.builder().total(Duration.ofSeconds(12)).start(Duration.ofSeconds(2)).build()
        def next = CallWindow.Remaining.builder().total(Duration.ofSeconds(7)).start(Duration.ofSeconds(2)).build()
        def exhausted = CallWindow.Remaining.builder().total(Duration.ZERO).build()
        def supplied = first
        def reads = []
        Supplier<CallWindow.Remaining> supplier = {
            reads << supplied
            supplied
        } as Supplier
        def window = suppliedWindow(supplier)
        reads.clear()

        when:
        def initial = window.remaining()
        supplied = next
        def intermediate = window.remaining()
        supplied = exhausted
        def finalSnapshot = window.remaining()

        then:
        reads == [first, next, exhausted]
        initial.is(first)
        intermediate.is(next)
        finalSnapshot.is(exhausted)
    }

    def "following reports the start allowance of the final read when it differs from the earlier reads"() {
        given:
        def first = CallWindow.Remaining.builder().total(Duration.ofSeconds(12)).start(Duration.ofSeconds(2)).build()
        def last = CallWindow.Remaining.builder().total(Duration.ofSeconds(7)).start(Duration.ofSeconds(1)).build()
        def supplied = first
        def window = CallWindow.following { supplied }

        when:
        def initial = window.remaining()
        supplied = last
        def finalRead = window.remaining()

        then:
        verifyAll {
            initial.start() == Optional.of(Duration.ofSeconds(2))
            finalRead.start() == Optional.of(Duration.ofSeconds(1))
            finalRead.total() == Duration.ofSeconds(7)
        }
    }

    def "a missing window supplier logs one required-field refusal"() {
        given:
        def log = new RefusalLogCapture()

        when:
        suppliedWindow(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Window supplier is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'window supplier')

        cleanup:
        log?.close()
    }

    def "a missing current snapshot logs one refusal"() {
        given:
        def window = suppliedWindow { null }
        def log = new RefusalLogCapture()

        when:
        window.remaining()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'The window supplier returned no snapshot'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'window snapshot')

        cleanup:
        log?.close()
    }
}
