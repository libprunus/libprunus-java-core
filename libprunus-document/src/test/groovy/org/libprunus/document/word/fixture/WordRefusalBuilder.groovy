package org.libprunus.document.word.fixture

import static org.libprunus.document.template.fixture.RefusedMarkers.unnamed

import org.libprunus.document.template.RefusedMarker
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.word.WordFill
import org.libprunus.document.word.WordInspection
import org.libprunus.document.word.WordLocation

class WordRefusalBuilder {
    private TemplateRefusal reason = TemplateRefusal.UNCLOSED_MARKER
    private RefusedMarker marker = unnamed()
    private WordLocation location = Locations.body(1)

    WordRefusalBuilder reason(TemplateRefusal reason) {
        this.reason = reason
        this
    }

    WordRefusalBuilder marker(RefusedMarker marker) {
        this.marker = marker
        this
    }

    WordRefusalBuilder location(WordLocation location) {
        this.location = location
        this
    }

    WordInspection.Refused inspection() {
        new WordInspection.Refused(reason, marker, location)
    }

    WordFill.Refused fill() {
        new WordFill.Refused(reason, marker, location)
    }
}
