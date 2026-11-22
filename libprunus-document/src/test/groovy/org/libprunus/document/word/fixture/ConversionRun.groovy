package org.libprunus.document.word.fixture

import org.libprunus.document.word.WordConversion
import org.libprunus.document.word.WordDocuments
import org.libprunus.document.word.WordLimits

final class ConversionRun {
    final WordConversion result
    final byte[] bytes

    private ConversionRun(WordConversion result, byte[] bytes) {
        this.result = result
        this.bytes = bytes
    }

    static ConversionRun of(String markdown, WordLimits limits = WordLimitsBuilder.limits()) {
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        WordConversion result = WordDocuments.fromMarkdown(markdown, limits, out)
        new ConversionRun(result, out.toByteArray())
    }

    WordReadback readback() {
        WordReadback.of(bytes)
    }
}
