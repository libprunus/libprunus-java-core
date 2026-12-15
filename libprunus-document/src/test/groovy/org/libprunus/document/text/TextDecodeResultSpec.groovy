package org.libprunus.document.text

import org.libprunus.document.text.fixture.BorrowedInput
import org.libprunus.document.text.fixture.TextRequests
import spock.lang.Specification

class TextDecodeResultSpec extends Specification {
    def 'returns complete decoded text a closed refusal or cancellation'() {
        given:
        def input = new BorrowedInput(content as byte[])
        def request = TextRequests.decode(input).maximumInputBytes(bytes).maximumCharacters(units)
                .cancelled { stopped }.build()

        when:
        def result = TextDecoding.decode(request)

        then:
        verifyAll {
            result == expected
            result.class.recordComponents*.name == fields
            !input.closed
        }

        where:
        content | bytes | units | stopped || expected                                                             | fields
        []      | 0     | 0     | false   || new TextDecodeResult.Decoded('')                                     | ['text']
        [65]    | 1     | 1     | false   || new TextDecodeResult.Decoded('A')                                    | ['text']
        [65]    | 0     | 1     | false   || new TextDecodeResult.Refused(TextDecodeResult.Reason.INPUT_LIMIT)      | ['reason']
        [65]    | 1     | 0     | false   || new TextDecodeResult.Refused(TextDecodeResult.Reason.CHARACTER_LIMIT)  | ['reason']
        [255]   | 1     | 0     | false   || new TextDecodeResult.Refused(TextDecodeResult.Reason.INVALID_ENCODING) | ['reason']
        [65]    | 1     | 1     | true    || new TextDecodeResult.Cancelled()                                     | []
    }
}
