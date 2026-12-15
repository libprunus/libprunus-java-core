package org.libprunus.document.text

import static java.nio.charset.StandardCharsets.UTF_8

import org.libprunus.document.text.fixture.BorrowedInput
import org.libprunus.document.text.fixture.TextRequests
import spock.lang.Specification

class TextDecodeRequestSpec extends Specification {
    def 'building a second request cannot replace the stream limits or cancellation on the first'() {
        given:
        def first = new BorrowedInput('one'.getBytes(UTF_8))
        def second = new BorrowedInput('second'.getBytes(UTF_8))
        def builder = TextRequests.decode(first).maximumInputBytes(3).maximumCharacters(3)
        def request = builder.build()
        builder.input(second).maximumInputBytes(0).maximumCharacters(0).cancelled { true }.build()

        when:
        def result = TextDecoding.decode(request)

        then:
        verifyAll {
            result == new TextDecodeResult.Decoded('one')
            !first.closed
            second.consumed == 0
            second.endProbes == 0
            !second.closed
        }
    }

    def 'rejects incomplete or negative decode budgets before observing the source'() {
        given:
        def input = new BorrowedInput([1] as byte[])
        def builder = TextDecodeRequest.builder().input(input)
        if (bytes != null) builder.maximumInputBytes(bytes)
        if (characters != null) builder.maximumCharacters(characters)

        when:
        builder.build()

        then:
        thrown(IllegalArgumentException)
        verifyAll {
            input.consumed == 0
            input.endProbes == 0
            !input.closed
        }

        where:
        bytes | characters
        null  | 0
        0     | null
        -1    | 0
        0     | -1
    }
}
