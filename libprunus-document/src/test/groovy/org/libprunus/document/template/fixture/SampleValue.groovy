package org.libprunus.document.template.fixture

import org.libprunus.document.template.TemplateValues

enum SampleValue {
    TEXT {
        TemplateValues.Builder addTo(TemplateValues.Builder builder, String name) {
            builder.text(name, 'reports')
        }
    },
    MARKDOWN {
        TemplateValues.Builder addTo(TemplateValues.Builder builder, String name) {
            builder.markdown(name, '**reports**')
        }
    },
    PART {
        TemplateValues.Builder addTo(TemplateValues.Builder builder, String name) {
            builder.part(name, [])
        }
    }

    abstract TemplateValues.Builder addTo(TemplateValues.Builder builder, String name)
}
