package org.libprunus.document.word.markdown.fixture

import org.libprunus.document.word.fixture.WordTemplateBuilder

final class MarkdownBases {
    private MarkdownBases() {}

    static byte[] styled() {
        WordTemplateBuilder.template().withBuiltInStyles().paragraph('{{body}}').build()
    }

    static byte[] localized() {
        WordTemplateBuilder.template().paragraphStyle('1', 'heading 1').paragraphStyle('2', 'heading 2').paragraph('{{body}}').build()
    }
}
