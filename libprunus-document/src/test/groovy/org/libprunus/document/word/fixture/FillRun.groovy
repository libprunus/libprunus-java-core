package org.libprunus.document.word.fixture

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.WordFill
import org.libprunus.document.word.WordLimits
import org.libprunus.document.word.WordTemplates

final class FillRun {
    final WordFill result
    final byte[] bytes

    private FillRun(WordFill result, byte[] bytes) {
        this.result = result
        this.bytes = bytes
    }

    static FillRun of(byte[] template, TemplateValues values, WordLimits limits = WordLimitsBuilder.limits()) {
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        WordFill result = WordTemplates.fill(new ByteArrayInputStream(template), values, limits, out)
        new FillRun(result, out.toByteArray())
    }

    static FillRun of(byte[] template, Map<String, String> texts, WordLimits limits = WordLimitsBuilder.limits()) {
        TemplateValues.Builder builder = TemplateValues.builder()
        texts.each { String name, String text -> builder.text(name, text) }
        of(template, builder.build(), limits)
    }

    WordReadback readback() {
        WordReadback.of(bytes)
    }
}
