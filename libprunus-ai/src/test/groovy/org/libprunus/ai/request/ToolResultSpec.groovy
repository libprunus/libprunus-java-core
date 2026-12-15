package org.libprunus.ai.request

import org.libprunus.ai.identity.ProviderCallId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import spock.lang.Specification

class ToolResultSpec extends Specification {
    private static final ProviderCallId CALL = new ProviderCallId('kite-call')
    private static final JsonString VALUE = new JsonString('kite inventory')
    private static final ToolError ERROR = new ToolError('kite store closed')

    def "an output associates the result value with the original provider call"() {
        when:
        def result = new ToolResult.Output(CALL, VALUE)

        then:
        verifyAll {
            result.call() == CALL
            result.value() == VALUE
            !result.toString().contains('kite inventory')
        }
    }

    def "a closed error associates the producer's error with the original provider call"() {
        when:
        def result = new ToolResult.ClosedError(CALL, ERROR)

        then:
        verifyAll {
            result.call() == CALL
            result.error() == ERROR
            !result.toString().contains('kite store closed')
        }
    }

    def "an output shaped like an error stays an output"() {
        given:
        def shaped = new JsonObject([new JsonMember('error', new JsonString('kite store closed'))])

        when:
        def result = new ToolResult.Output(CALL, shaped)

        then:
        verifyAll {
            result instanceof ToolResult.Output
            !(result instanceof ToolResult.ClosedError)
            result.value() == shaped
        }
    }

    def "an output rejects a missing #subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new ToolResult.Output(call, value)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        call | value || subject                  | message
        null | VALUE || 'provider call identity' | 'Provider call identity is required'
        CALL | null  || 'tool result'            | 'Tool result is required'
    }

    def "a closed error rejects a missing #subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new ToolResult.ClosedError(call, error)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        call | error || subject                  | message
        null | ERROR || 'provider call identity' | 'Provider call identity is required'
        CALL | null  || 'tool error'             | 'Tool error is required'
    }

    def "a tool error rejects a blank or missing message"() {
        when:
        new ToolError(message)

        then:
        thrown(IllegalArgumentException)

        where:
        message << [null, '', '   ']
    }
}
