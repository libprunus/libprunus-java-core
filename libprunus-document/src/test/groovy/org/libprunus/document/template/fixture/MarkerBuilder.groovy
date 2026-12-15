package org.libprunus.document.template.fixture

import org.libprunus.document.template.syntax.TemplateSegment

class MarkerBuilder {
    private TemplateSegment.Kind kind = TemplateSegment.Kind.TEXT
    private String name = 'group'
    private int start = 0
    private int end = 9

    MarkerBuilder kind(TemplateSegment.Kind kind) {
        this.kind = kind
        this
    }

    MarkerBuilder name(String name) {
        this.name = name
        this
    }

    MarkerBuilder start(int start) {
        this.start = start
        this
    }

    MarkerBuilder end(int end) {
        this.end = end
        this
    }

    TemplateSegment.Marker build() {
        new TemplateSegment.Marker(kind, name, start, end)
    }
}
