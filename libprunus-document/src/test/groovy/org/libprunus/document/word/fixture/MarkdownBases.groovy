package org.libprunus.document.word.fixture

final class MarkdownBases {
    private MarkdownBases() {}

    static byte[] styled() {
        WordTemplateBuilder.template().withBuiltInStyles().paragraph('{{body}}').build()
    }

    static byte[] localized() {
        WordTemplateBuilder.template().paragraphStyle('1', 'heading 1').paragraphStyle('2', 'heading 2').paragraph('{{body}}').build()
    }
}
