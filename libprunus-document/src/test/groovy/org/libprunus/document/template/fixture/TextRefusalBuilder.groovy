package org.libprunus.document.template.fixture

import org.libprunus.document.template.RefusedMarker
import org.libprunus.document.template.TemplateInspection
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.TextFill

class TextRefusalBuilder {
    private TemplateRefusal reason = TemplateRefusal.UNCLOSED_MARKER
    private RefusedMarker marker = RefusedMarkers.unnamed()
    private int line = 1
    private int column = 1

    TextRefusalBuilder reason(TemplateRefusal reason) {
        this.reason = reason
        this
    }

    TextRefusalBuilder marker(RefusedMarker marker) {
        this.marker = marker
        this
    }

    TextRefusalBuilder line(int line) {
        this.line = line
        this
    }

    TextRefusalBuilder column(int column) {
        this.column = column
        this
    }

    TemplateInspection.Refused inspection() {
        new TemplateInspection.Refused(reason, marker, line, column)
    }

    TextFill.Refused fill() {
        new TextFill.Refused(reason, marker, line, column)
    }
}
