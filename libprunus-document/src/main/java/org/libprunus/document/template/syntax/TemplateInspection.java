package org.libprunus.document.template.syntax;

import org.libprunus.document.template.RefusedMarker;
import org.libprunus.document.template.TemplatePosition;
import org.libprunus.document.template.TemplateRefusal;

public sealed interface TemplateInspection {
    record Misplaced(TemplatePlacementRefusal reason, TemplatePosition position) implements TemplateInspection {}

    /**
     * A template that does not parse.
     *
     * @param reason what is wrong
     * @param marker the names the offending marker gives
     * @param line the 1-based line of the offending marker
     * @param column the 1-based column, in UTF-16 chars, of the offending marker
     */
    record Refused(TemplateRefusal reason, RefusedMarker marker, int line, int column) implements TemplateInspection {}
}
