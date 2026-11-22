package org.libprunus.document.template;

import java.util.List;

public sealed interface TemplateInspection {
    /**
     * A template that parses.
     *
     * @param fields the fields in order of first appearance, each with where its markers start
     */
    record Declared(List<PlacedField<TemplatePosition>> fields) implements TemplateInspection {
        public Declared {
            fields = List.copyOf(fields);
        }
    }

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
