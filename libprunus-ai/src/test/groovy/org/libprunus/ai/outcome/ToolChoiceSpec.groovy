package org.libprunus.ai.outcome

import static org.libprunus.ai.request.fixture.RequestTestData.DIGEST_BYTES

import org.libprunus.ai.identity.ProviderCallId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.ToolReference
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonString
import spock.lang.Specification

class ToolChoiceSpec extends Specification {
    private static final ToolReference TOOL = new ToolReference('lookup', Bytes.copyOf(new byte[DIGEST_BYTES]))
    private static final ProviderCallId CALL = new ProviderCallId('kite-call')
    private static final JsonString ARGUMENTS = new JsonString('private-inventory')

    def "retains the selected call and arguments and omits the arguments from its rendering"() {
        when:
        def choice = new ToolChoice(TOOL, CALL, ARGUMENTS)

        then:
        choice.tool() == TOOL
        choice.call() == CALL
        choice.arguments() == ARGUMENTS
        !choice.toString().contains('private-inventory')
    }

    def "refuses a missing #subject"() {
        given:
        def log = new RefusalLogCapture(ToolChoice.packageName)

        when:
        new ToolChoice(tool, call, arguments)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        tool | call | arguments || subject            | message
        null | CALL | ARGUMENTS || 'tool reference'    | 'Tool reference is required'
        TOOL | null | ARGUMENTS || 'provider call id'  | 'Provider call id is required'
        TOOL | CALL | null      || 'tool arguments'    | 'Tool arguments are required'
    }
}
