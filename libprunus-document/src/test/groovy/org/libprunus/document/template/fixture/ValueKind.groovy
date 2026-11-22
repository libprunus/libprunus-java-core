package org.libprunus.document.template.fixture

import org.libprunus.document.template.TemplateValues

enum ValueKind {
    TEXT {
        TemplateValues.Builder add(TemplateValues.Builder builder, String name, String value) {
            builder.text(name, value)
        }
    },
    MARKDOWN {
        TemplateValues.Builder add(TemplateValues.Builder builder, String name, String value) {
            builder.markdown(name, value)
        }
    }

    abstract TemplateValues.Builder add(TemplateValues.Builder builder, String name, String value)
}
