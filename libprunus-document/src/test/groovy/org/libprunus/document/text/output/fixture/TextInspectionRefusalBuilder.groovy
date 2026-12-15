package org.libprunus.document.text.output.fixture

import org.libprunus.document.template.RefusedMarker
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.fixture.RefusedMarkers
import org.libprunus.document.text.output.TextInspection

class TextInspectionRefusalBuilder {
    private TemplateRefusal reason = TemplateRefusal.UNCLOSED_MARKER
    private RefusedMarker marker = RefusedMarkers.unnamed()
    private int line = 1
    private int column = 1

    TextInspectionRefusalBuilder reason(TemplateRefusal reason) {
        this.reason = reason
        this
    }

    TextInspectionRefusalBuilder marker(RefusedMarker marker) {
        this.marker = marker
        this
    }

    TextInspectionRefusalBuilder line(int line) {
        this.line = line
        this
    }

    TextInspectionRefusalBuilder column(int column) {
        this.column = column
        this
    }

    TextInspection.Refused inspection() {
        new TextInspection.Refused(reason, marker, line, column)
    }
}
