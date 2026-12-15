package org.libprunus.document.text

import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.text.fixture.BorrowedInput
import org.libprunus.document.text.fixture.TextRequests
import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class TextExtractionLimitsSpec extends Specification {
    def 'stops at the smaller document or caller bound even when the borrowed source has trailing bytes'() {
        given:
        def input = new BorrowedInput(new byte[effective + 2])
        def limits = TextRequests.limits().maximumInputBytes(caller).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract('book.txt', input).limits(limits).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Refused(TextExtractionRefusal.INPUT_LIMIT)
            input.consumed == effective + 1
            input.endProbes == 0
            !input.closed
        }

        where:
        caller                                    || effective
        5                                         || 5
        TextExtractionLimits.DOCUMENT_INPUT_BYTES || TextExtractionLimits.DOCUMENT_INPUT_BYTES
        Long.MAX_VALUE                            || TextExtractionLimits.DOCUMENT_INPUT_BYTES
    }

    def 'rejects missing format limits and missing or negative byte bounds at construction'() {
        given:
        def builder = TextExtractionLimits.builder()
        if (input != null) builder.maximumInputBytes(input)
        if (output != null) builder.maximumOutputBytes(output)
        if (markdown) builder.markdown(MarkdownLimits.builder().build())
        if (word) builder.word(WordLimitsBuilder.limits())

        when:
        builder.build()

        then:
        thrown(failure)

        where:
        input | output | markdown | word  || failure
        null  | 0      | true     | true  || IllegalArgumentException
        0     | null   | true     | true  || IllegalArgumentException
        -1    | 0      | true     | true  || IllegalArgumentException
        0     | -1     | true     | true  || IllegalArgumentException
        0     | 0      | false    | true  || NullPointerException
        0     | 0      | true     | false || NullPointerException
    }
}
