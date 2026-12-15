package org.libprunus.document.word.template.fixture

import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.ExternalRelationships

enum InlineHost {
    INLINE_CONTENT_CONTROL {
        WordTemplateBuilder paragraph(WordTemplateBuilder builder, String before, String text, String after) {
            builder.inlineContentControl(before, text, after)
        }

        ExternalRelationships relationships() {
            new ExternalRelationships([])
        }
    },
    HYPERLINK {
        WordTemplateBuilder paragraph(WordTemplateBuilder builder, String before, String text, String after) {
            builder.hyperlinkParagraph(before, text, after)
        }

        ExternalRelationships relationships() {
            new ExternalRelationships([BaseTemplates.HYPERLINK_RELATIONSHIP])
        }
    }

    abstract ExternalRelationships relationships()

    abstract WordTemplateBuilder paragraph(WordTemplateBuilder builder, String before, String text, String after)
}
