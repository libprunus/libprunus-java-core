package org.libprunus.document.word.fixture

enum InlineHost {
    INLINE_CONTENT_CONTROL {
        WordTemplateBuilder paragraph(WordTemplateBuilder builder, String before, String text, String after) {
            builder.inlineContentControl(before, text, after)
        }
    },
    HYPERLINK {
        WordTemplateBuilder paragraph(WordTemplateBuilder builder, String before, String text, String after) {
            builder.hyperlinkParagraph(before, text, after)
        }
    }

    abstract WordTemplateBuilder paragraph(WordTemplateBuilder builder, String before, String text, String after)
}
