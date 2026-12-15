package org.libprunus.ai.outcome

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.outcome.RetryAfterKind.*

import java.time.Duration
import java.time.Instant
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.outcome.fixture.OutcomeFacts
import spock.lang.Specification

class RetryAfterParserSpec extends Specification {

    private static final Instant OBSERVED = Instant.parse('1994-11-06T08:49:36Z')
    private static final String OVERFLOW = ' 9223372036854775808\t'

    def "retry-after distinguishes four parse results at the field and duration bounds"() {
        when:
        def result = RetryAfterParser.parse(fields, cap, OBSERVED)

        then:
        result == expected

        where:
        fields | cap || expected
        [] | 20 || new RetryAfter.Missing()
        ['1', '1'] | 20 || new RetryAfter.Invalid()
        [''] | 20 || new RetryAfter.Invalid()
        ['1, 2'] | 20 || new RetryAfter.Invalid()
        ['+1'] | 20 || new RetryAfter.Invalid()
        ['-1'] | 20 || new RetryAfter.Invalid()
        ['１２'] | 20 || new RetryAfter.Invalid()
        [' 5\t'] | 3 || new RetryAfter.Valid(Duration.ofSeconds(5))
        [' 5\t'] | 2 || new RetryAfter.Invalid()
        ['0'] | 1 || new RetryAfter.Valid(Duration.ZERO)
        ['0005'] | 20 || new RetryAfter.Valid(Duration.ofSeconds(5))
        [Long.toString(Long.MAX_VALUE)] | 19 || new RetryAfter.Valid(Duration.ofSeconds(Long.MAX_VALUE))
        [OVERFLOW] | 21 || new RetryAfter.TooLarge(new RetryDelayOriginal(OVERFLOW))
        [OVERFLOW] | 20 || new RetryAfter.Invalid()
        ['9223372036854775808x'] | 20 || new RetryAfter.Invalid()
    }

    def "retry-after converts #scenario HTTP dates to exact delays or an invalid result"() {
        given:
        def observed = OBSERVED.plusMillis(offsetMillis)

        when:
        def result = RetryAfterParser.parse([field], 64, observed)

        then:
        result == expected

        where:
        scenario                 | field                            | offsetMillis || expected
        'future IMF-fixdate'     | 'Sun, 06 Nov 1994 08:49:37 GMT'   | 500          || new RetryAfter.Valid(Duration.ofMillis(500))
        'future RFC 850'         | 'Sunday, 06-Nov-94 08:49:37 GMT'  | 500          || new RetryAfter.Valid(Duration.ofMillis(500))
        'future asctime'         | 'Sun Nov  6 08:49:37 1994'        | 500          || new RetryAfter.Valid(Duration.ofMillis(500))
        'same instant'           | 'Sun, 06 Nov 1994 08:49:36 GMT'   | 0            || new RetryAfter.Valid(Duration.ZERO)
        'past instant'           | 'Sun, 06 Nov 1994 08:49:36 GMT'   | 500          || new RetryAfter.Valid(Duration.ZERO)
        'numeric time zone'      | 'Sun, 06 Nov 1994 08:49:37 +0000' | 0            || new RetryAfter.Invalid()
        'mismatched weekday'     | 'Sat, 06 Nov 1994 08:49:37 GMT'   | 0            || new RetryAfter.Invalid()
        'misplaced leap second'  | 'Sun, 06 Nov 1994 08:49:60 GMT'   | 0            || new RetryAfter.Invalid()
    }

    def "retry-after refuses an invalid field cap with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(RetryAfterParser.packageName)

        when:
        RetryAfterParser.parse([PROBE], cap, OBSERVED)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Retry after field limit must be positive'
        log.assertRefusal(RefusalRule.POSITIVE.label(), 'retry after field limit')

        cleanup:
        log?.close()

        where:
        cap << [0, -1]
    }

    def "retry-after refuses #scenario with one sanitized DEBUG event and an Invalid result"() {
        given:
        def log = new RefusalLogCapture(RetryAfterParser.packageName)

        when:
        def result = RetryAfterParser.parse(fields, cap, OBSERVED)

        then:
        result == new RetryAfter.Invalid()
        log.assertRefusal(rule.label(), 'retry after field')

        cleanup:
        log?.close()

        where:
        scenario           | fields        | cap || rule
        'duplicate fields' | [PROBE, '1'] | 64  || RefusalRule.DUPLICATE_FIELDS
        'oversized field'  | [PROBE]      | 2   || RefusalRule.LIMIT_EXCEEDED
        'blank field'      | [' \t']       | 2   || RefusalRule.BLANK_FIELD
        'malformed field'  | [PROBE]      | 64  || RefusalRule.MALFORMED_FIELD
        'unpaired surrogate' | [PROBE + String.valueOf((char) 0xD800)] | 64 || RefusalRule.UNPAIRED_SURROGATE
    }

    def "retry-after returns #scenario without a refusal event"() {
        given:
        def log = new RefusalLogCapture(RetryAfterParser.packageName)

        when:
        def result = RetryAfterParser.parse(fields, 64, OBSERVED)

        then:
        result == expected
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        scenario              | fields                            || expected
        'missing'             | []                                || new RetryAfter.Missing()
        'valid delta seconds' | [' 5\t']                          || new RetryAfter.Valid(Duration.ofSeconds(5))
        'valid HTTP date'     | ['Sun, 06 Nov 1994 08:49:37 GMT'] || new RetryAfter.Valid(Duration.ofSeconds(1))
    }

    def "retry-after applies the UTF-8 byte budget before syntax validation at cap #cap"() {
        given:
        def log = new RefusalLogCapture(RetryAfterParser.packageName)
        def field = PROBE + 'é'

        when:
        def result = RetryAfterParser.parse([field], cap, OBSERVED)

        then:
        result == new RetryAfter.Invalid()
        log.assertRefusal(rule, 'retry after field')

        cleanup:
        log?.close()

        where:
        cap                 || rule
        PROBE.length() + 1  || RefusalRule.LIMIT_EXCEEDED.label()
        PROBE.length() + 2  || RefusalRule.MALFORMED_FIELD.label()
    }

    def "transport derives #kind from the parsed delay carried by confirmed temporary non-execution"() {
        when:
        def parsed = RetryAfterParser.parse(fields, 32, OBSERVED)
        def transport = TransportEvidence.builder().status(429).retryAfter(parsed).build()
        def outcome = new CallOutcome.TurnedAway(parsed, OutcomeFacts.observation(transport))

        then:
        verifyAll {
            outcome.delay().is(parsed)
            outcome.evidence().transport().status() == Optional.of(429)
            outcome.evidence().transport().retryAfter() == Optional.of(kind)
            outcome.delay() == expected
        }

        where:
        fields     || kind      | expected
        ['3']      || VALID     | new RetryAfter.Valid(Duration.ofSeconds(3))
        []         || MISSING   | new RetryAfter.Missing()
        ['bad']    || INVALID   | new RetryAfter.Invalid()
        [OVERFLOW] || TOO_LARGE | new RetryAfter.TooLarge(new RetryDelayOriginal(OVERFLOW))
    }
}
