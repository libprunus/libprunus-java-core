package org.libprunus.document.text

import static java.nio.charset.StandardCharsets.UTF_8

import org.libprunus.document.text.fixture.BorrowedInput
import org.libprunus.document.text.fixture.TextRequests
import spock.lang.Specification

class TextExtractionRequestSpec extends Specification {
    def 'keeps the trusted name input budgets and cancellation on the request that supplied them'() {
        given:
        def first = new BorrowedInput('**one**'.getBytes(UTF_8))
        def second = new BorrowedInput('two'.getBytes(UTF_8))
        def builder = TextRequests.extract('notes.md', first)
        def request = builder.build()
        builder.input(second).originalName('notes.txt').limits(TextRequests.limits().maximumOutputBytes(0).build())
                .cancelled { true }.build()

        when:
        def result = TextExtraction.extract(request)

        then:
        verifyAll {
            result == new TextExtractionResult.Extracted('one')
            !first.closed
            second.consumed == 0
            second.endProbes == 0
            !second.closed
        }
    }

    def 'requires a trusted name and limits before borrowing the source'() {
        given:
        def input = new BorrowedInput([1] as byte[])
        def builder = TextExtractionRequest.builder().input(input)
        if (nameSet) builder.originalName('notes.txt')
        if (limitsSet) builder.limits(TextRequests.limits().build())

        when:
        builder.build()

        then:
        thrown(NullPointerException)
        verifyAll {
            input.consumed == 0
            input.endProbes == 0
            !input.closed
        }

        where:
        nameSet | limitsSet
        true    | false
        false   | true
    }
}
