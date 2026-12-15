package org.libprunus.document.word.template.fixture

import org.libprunus.document.word.fixture.WordTemplateBuilder

enum SpanningTemplate {
    BODY_TO_CELL {
        byte[] build() {
            WordTemplateBuilder.template()
                    .paragraph('Intro')
                    .paragraph('{{#group}}')
                    .table([['{{name}}', '{{/group}}']])
                    .build()
        }
    },
    CELL_TO_BODY {
        byte[] build() {
            WordTemplateBuilder.template()
                    .table([['{{#group}}']])
                    .paragraph('{{name}}')
                    .paragraph('{{/group}}')
                    .build()
        }
    },
    TWO_TABLES {
        byte[] build() {
            WordTemplateBuilder.template()
                    .table([['{{#group}}']])
                    .paragraph('{{name}}')
                    .table([['{{/group}}']])
                    .build()
        }
    }

    abstract byte[] build()
}
