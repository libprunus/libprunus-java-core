package org.libprunus.ai.outcome

import java.time.Instant
import spock.lang.Specification

class RetryDelayOriginalSpec extends Specification {

    def "original retry delays compare by the exact field and share a hash for equal fields"() {
        given:
        def field = ' 9223372036854775808\t'

        when:
        def first = RetryAfterParser.parse([field], 32, Instant.EPOCH)
        def second = RetryAfterParser.parse([field], 32, Instant.EPOCH)
        def trimmed = RetryAfterParser.parse([field.trim()], 32, Instant.EPOCH)

        then:
        first instanceof RetryAfter.TooLarge
        second instanceof RetryAfter.TooLarge
        trimmed instanceof RetryAfter.TooLarge
        first.original() == second.original()
        first.original().hashCode() == second.original().hashCode()
        first == second
        first != trimmed
    }
}
