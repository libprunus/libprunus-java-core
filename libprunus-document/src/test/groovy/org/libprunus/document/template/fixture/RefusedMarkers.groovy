package org.libprunus.document.template.fixture

import org.libprunus.document.template.RefusedMarker
import org.libprunus.document.template.TemplateRefusal

final class RefusedMarkers {
    static final Map<TemplateRefusal, RefusedMarker> BY_REASON = [
        (TemplateRefusal.EMPTY_NAME)            : unnamed(),
        (TemplateRefusal.NAME_TOO_LONG)         : unnamed(),
        (TemplateRefusal.INVALID_NAME_CHARACTER): unnamed(),
        (TemplateRefusal.UNCLOSED_MARKER)       : unnamed(),
        (TemplateRefusal.UNCLOSED_PART)         : named('batch'),
        (TemplateRefusal.UNEXPECTED_PART_END)   : named('batch'),
        (TemplateRefusal.MISMATCHED_PART_END)   : inOpenPart('row', 'batch'),
        (TemplateRefusal.NESTED_PART)           : inOpenPart('row', 'batch'),
        (TemplateRefusal.CONFLICTING_FIELD)     : named('group'),
        (TemplateRefusal.SCALAR_LIST_IN_PART)   : inOpenPart('group', 'batch'),
        (TemplateRefusal.RESERVED_LIST_SUFFIX)  : unnamed()]

    private RefusedMarkers() {}

    static RefusedMarker.Unnamed unnamed() {
        new RefusedMarker.Unnamed()
    }

    static RefusedMarker.Named named(String name) {
        new RefusedMarker.Named(name)
    }

    static RefusedMarker.InOpenPart inOpenPart(String name, String openPart) {
        new RefusedMarker.InOpenPart(name, openPart)
    }
}
