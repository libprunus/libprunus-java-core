package org.libprunus.document.text.output.fixture

import org.libprunus.document.template.RefusedMarker
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.fixture.RefusedMarkers
import org.libprunus.document.text.output.TextFill

class TextFillRefusalBuilder {
    private TemplateRefusal reason = TemplateRefusal.UNCLOSED_MARKER
    private RefusedMarker marker = RefusedMarkers.unnamed()
    private int line = 1
    private int column = 1

    TextFillRefusalBuilder reason(TemplateRefusal reason) {
        this.reason = reason
        this
    }

    TextFillRefusalBuilder marker(RefusedMarker marker) {
        this.marker = marker
        this
    }

    TextFillRefusalBuilder line(int line) {
        this.line = line
        this
    }

    TextFillRefusalBuilder column(int column) {
        this.column = column
        this
    }

    TextFill.Refused fill() {
        new TextFill.Refused(reason, marker, line, column)
    }
}
