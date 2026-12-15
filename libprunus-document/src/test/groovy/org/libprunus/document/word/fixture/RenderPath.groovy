package org.libprunus.document.word.fixture

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.WordDocuments
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.template.WordTemplates

enum RenderPath {
    FILL,
    FROM_MARKDOWN

    static List<List<Object>> withEachPath(List<List<Object>> rows) {
        RenderPath.values().toList().collectMany { RenderPath path -> rows.collect { List<Object> row -> [path] + row } }
    }

    static byte[] placeholderTemplate() {
        WordTemplateBuilder.template().paragraph('{{body}}').build()
    }

    static WordReadback fill(String markdown, byte[] template = placeholderTemplate(), WordLimits limits = WordLimitsBuilder.limits()) {
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        WordTemplates.fill(new ByteArrayInputStream(template), TemplateValues.builder().markdown('body', markdown).build(), limits, out)
        WordReadback.of(out.toByteArray())
    }

    WordReadback render(String markdown, WordLimits limits = WordLimitsBuilder.limits()) {
        if (this == FILL) {
            return fill(markdown, placeholderTemplate(), limits)
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        WordDocuments.fromMarkdown(markdown, limits, out)
        WordReadback.of(out.toByteArray())
    }
}
