package org.libprunus.document.text.fixture

import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.text.TextDecodeRequest
import org.libprunus.document.text.TextExtractionLimits
import org.libprunus.document.text.TextExtractionRequest
import org.libprunus.document.word.fixture.WordLimitsBuilder

final class TextRequests {
    private TextRequests() {}

    static TextDecodeRequest.Builder decode(InputStream input) {
        TextDecodeRequest.builder().input(input)
                .maximumInputBytes(Long.MAX_VALUE).maximumCharacters(Integer.MAX_VALUE)
    }

    static TextExtractionLimits.Builder limits() {
        TextExtractionLimits.builder()
                .maximumInputBytes(Long.MAX_VALUE)
                .maximumOutputBytes(Integer.MAX_VALUE)
                .markdown(MarkdownLimits.builder().build())
                .word(WordLimitsBuilder.limits())
    }

    static TextExtractionRequest.Builder extract(String originalName, InputStream input) {
        TextExtractionRequest.builder().originalName(originalName).input(input).limits(limits().build())
    }
}
