package org.libprunus.ai.outcome

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE_NUMBER

import java.time.Duration
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class RetryAfterSpec extends Specification {

    def "a retry delay of #delay is valid without emitting a refusal"() {
        given:
        def log = new RefusalLogCapture(RetryAfter.packageName)

        when:
        def retry = new RetryAfter.Valid(delay)

        then:
        retry.value() == delay
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        delay << [Duration.ZERO, Duration.ofSeconds(Long.MAX_VALUE)]
    }

    def "a typed retry delay of #delay refuses and logs one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(RetryAfter.packageName)

        when:
        new RetryAfter.Valid(delay)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Retry delay must be nonnegative'
        log.assertRefusal(RefusalRule.NONNEGATIVE.label(), 'retry delay', probe)

        cleanup:
        log?.close()

        where:
        delay                              || probe
        Duration.ofSeconds(-PROBE_NUMBER) || PROBE_NUMBER.toString()
        Duration.ofNanos(-1)              || 'PT-0.000000001S'
    }
}
