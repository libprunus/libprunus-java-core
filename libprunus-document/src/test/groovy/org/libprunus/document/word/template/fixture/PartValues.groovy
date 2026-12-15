package org.libprunus.document.word.template.fixture

import org.libprunus.document.template.TemplateValues

final class PartValues {
    private PartValues() {}

    static TemplateValues item(String label) {
        TemplateValues.builder().text('label', label).build()
    }

    static TemplateValues group(String name, String amount) {
        TemplateValues.builder().text('name', name).text('amount', amount).build()
    }

    static TemplateValues named(String name) {
        TemplateValues.builder().text('name', name).build()
    }
}
