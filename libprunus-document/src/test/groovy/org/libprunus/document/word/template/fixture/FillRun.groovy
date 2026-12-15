package org.libprunus.document.word.template.fixture

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.packagefile.WordPolicy
import org.libprunus.document.word.template.WordFill
import org.libprunus.document.word.template.WordTemplates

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

    static FillRun ofScalarLists(byte[] template, TemplateValues values) {
        def out = new ByteArrayOutputStream()
        def preparation = prepareScalarLists(template: new ByteArrayInputStream(template), values: values,
            limits: WordLimitsBuilder.limits(), policy: WordPolicy.DEFAULT)
        new FillRun(WordTemplates.write(preparation, out), out.toByteArray())
    }

    static def prepareScalarLists(Map request) {
        // An omitted batch allowance keeps individual limit failures on the refusal path.
        WordTemplates.prepare(request.template, request.values, request.limits, request.policy, request.allowance)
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
