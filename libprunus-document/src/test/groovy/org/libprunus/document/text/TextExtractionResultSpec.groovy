package org.libprunus.document.text

import static java.nio.charset.StandardCharsets.UTF_8

import org.libprunus.document.text.fixture.BorrowedInput
import org.libprunus.document.text.fixture.TextRequests
import spock.lang.Specification

class TextExtractionResultSpec extends Specification {
    def 'returns complete extracted text or a refusal or cancellation with no partial payload'() {
        given:
        def input = new BorrowedInput(markdown.getBytes(UTF_8))
        def request = TextRequests.extract('note.md', input).limits(TextRequests.limits().maximumOutputBytes(bytes).build())
                .cancelled { stopped }.build()

        when:
        def result = TextExtraction.extract(request)

        then:
        verifyAll {
            result == expected
            result.class.recordComponents*.name == fields
            !input.closed
        }

        where:
        markdown | bytes | stopped || expected                                                         | fields
        '---'    | 0     | false   || new TextExtractionResult.Extracted('')                           | ['text', 'pages', 'flaggedCodePoints']
        '**ab**' | 2     | false   || new TextExtractionResult.Extracted('ab')                         | ['text', 'pages', 'flaggedCodePoints']
        '**ab**' | 1     | false   || new TextExtractionResult.Refused(TextExtractionRefusal.OUTPUT_LIMIT) | ['reason']
        '**ab**' | 2     | true    || new TextExtractionResult.Cancelled()                             | []
    }
}
