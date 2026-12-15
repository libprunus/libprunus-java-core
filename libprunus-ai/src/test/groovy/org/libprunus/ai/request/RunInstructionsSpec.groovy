package org.libprunus.ai.request

import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class RunInstructionsSpec extends Specification {
    def "preserves the bytes of a valid supplementary character and line ending"() {
        given:
        def valid = Bytes.copyOf(HexFormat.of().parseHex('f09faa810d0a'))

        when:
        def instructions = new RunInstructions(valid)

        then:
        verifyAll {
            instructions.utf8() == valid
            instructions.utf8() == utf8('🪁\r\n')
            instructions.utf8() != utf8('🪁\n')
        }
    }

    def "rejects #malformed UTF-8"() {
        given:
        def invalid = Bytes.copyOf(HexFormat.of().parseHex(hexadecimal))

        when:
        new RunInstructions(invalid)

        then:
        def refusal = thrown(exception)
        refusal.message == 'Run instructions must contain valid UTF-8'

        where:
        malformed                 | hexadecimal || exception
        'isolated continuation'  | '80'        || IllegalArgumentException
        'overlong encoding'      | 'c0af'      || IllegalArgumentException
        'encoded surrogate'      | 'eda080'    || IllegalArgumentException
        'truncated code point'   | 'f09faa'    || IllegalArgumentException
    }

    def "rejects empty run instruction bytes"() {
        given:
        def bytes = Bytes.copyOf(new byte[0])

        when:
        new RunInstructions(bytes)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Run instructions must be nonempty'
    }
}
