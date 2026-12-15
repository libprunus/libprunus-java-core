package org.libprunus.document.template.fixture

import org.libprunus.document.template.syntax.TemplateSegment

class LiteralBuilder {
    private String text = 'summary'
    private int start = 0
    private int end = 7

    LiteralBuilder text(String text) {
        this.text = text
        this
    }

    LiteralBuilder start(int start) {
        this.start = start
        this
    }

    LiteralBuilder end(int end) {
        this.end = end
        this
    }

    TemplateSegment.Literal build() {
        new TemplateSegment.Literal(text, start, end)
    }
}
