package org.libprunus.ai.outcome

import java.time.Duration
import java.time.Instant
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class ReceivedHeadersSpec extends Specification {

    def "parsed fields at exact count and UTF-8 representation caps retain case order and duplicates"() {
        given:
        def limits = ReceptionLimits.builder().headerCount(2).headerBytes(17).build()

        when:
        def headers = ReceivedHeaders.builder(limits).accept('X-A', 'é').accept('x-a', 'b').build()

        then:
        headers.fields().collect { [it.name(), it.value()] } == [['X-A', 'é'], ['x-a', 'b']]
    }

    def "parsed fields reject the first excess #budget with one safe event"() {
        given:
        def log = new RefusalLogCapture(ReceivedHeaders.packageName)
        def limits = ReceptionLimits.builder().headerCount(count).headerBytes(bytes).build()

        when:
        ReceivedHeaders.builder(limits).accept('X-A', 'é').accept('x-a', 'b').build()

        then:
        thrown(IllegalArgumentException)
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), subject)

        cleanup:
        log?.close()

        where:
        budget    | count | bytes || subject
        'field'   | 1     | 17    || 'header count'
        'byte'    | 2     | 16    || 'header bytes'
        'of both' | 1     | 16    || 'header count'
    }

    def "bulk count admission accepts the exact cap and refuses the first excess"() {
        given:
        def limits = ReceptionLimits.builder().headerCount(2).build()

        expect:
        ReceivedHeaders.admitsCount(limits, count) == admitted

        where:
        count || admitted
        0     || true
        2     || true
        3     || false
    }

    def "bounded receipt supplies all case-insensitive Retry-After values to the parser"() {
        given:
        def limits = ReceptionLimits.builder().headerBytes(64).build()
        def builder = ReceivedHeaders.builder(limits)
        fields.each { name, value -> builder.accept(name, value) }

        when:
        def parsed = builder.build().inspectRetryAfter(Instant.EPOCH)

        then:
        parsed == expected

        where:
        fields                                                     || expected
        [['X-Marker', '2']]                                        || new RetryAfter.Missing()
        [['rEtRy-AfTeR', '2']]                                      || new RetryAfter.Valid(Duration.ofSeconds(2))
        [['Retry-After', '2'], ['retry-after', '2']]                 || new RetryAfter.Invalid()
        [['Retry-After', '09223372036854775808']]                    || new RetryAfter.TooLarge(new RetryDelayOriginal('09223372036854775808'))
    }

    def 'receipt field equality preserves both original spelling and exact value'() {
        given:
        def limits = ReceptionLimits.builder().build()
        def original = ReceivedHeaders.builder(limits).accept('X-Receipt', 'accepted').build().fields().first()
        def candidate = ReceivedHeaders.builder(limits).accept(name, value).build().fields().first()

        when:
        def retained = [original, candidate].toSet()

        then:
        verifyAll {
            original.equals(candidate) == (expected == 1)
            candidate.equals(original) == (expected == 1)
            retained.size() == expected
            !original.equals(null)
        }

        where:
        name        | value       || expected
        'X-Receipt' | 'accepted'  || 1
        'x-receipt' | 'accepted'  || 2
        'X-Receipt' | 'duplicate' || 2
    }
}
