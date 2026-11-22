package org.libprunus.document.word.fixture

final class ContentControlTemplates {
    private ContentControlTemplates() {}

    static byte[] startInControl() {
        WordTemplateBuilder.template()
                .paragraph('Intro')
                .contentControl('{{#group}}')
                .paragraph('{{name}}')
                .paragraph('{{/group}}')
                .build()
    }

    static byte[] endInControl() {
        WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{#group}}')
                .paragraph('{{name}}')
                .contentControl('{{/group}}')
                .build()
    }
}
