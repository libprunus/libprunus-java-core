package org.libprunus.document.word.inspection;

import java.util.List;
import org.libprunus.document.template.PlacedField;
import org.libprunus.document.template.RefusedMarker;
import org.libprunus.document.template.TemplateRefusal;
import org.libprunus.document.word.structure.WordLocation;

public sealed interface WordInspection {
    /**
     * A template whose placeholders parse and sit where Word can hold them.
     *
     * @param fields the fields in order of first appearance, each with the paragraphs its markers sit in
     * @param externalRelationships the external relationship types in package order
     */
    record Declared(List<PlacedField<WordLocation>> fields, ExternalRelationships externalRelationships)
            implements WordInspection {
        public Declared(List<PlacedField<WordLocation>> fields) {
            this(fields, new ExternalRelationships(List.of()));
        }

        public Declared {
            fields = List.copyOf(fields);
        }
    }

    /**
     * A template whose placeholders do not parse.
     *
     * @param reason what is wrong
     * @param marker the names the offending marker gives
     * @param location where the offending paragraph sits; a block element the template holds outside any paragraph
     *     takes one paragraph number in its story
     */
    record Refused(TemplateRefusal reason, RefusedMarker marker, WordLocation location) implements WordInspection {}

    /**
     * A template whose markers parse but sit where Word cannot hold them.
     *
     * @param reason what is wrong
     * @param location where the offending paragraph sits; a block element the template holds outside any paragraph
     *     takes one paragraph number in its story
     */
    record Misplaced(WordPlacementRefusal reason, WordLocation location) implements WordInspection {}

    record Cancelled() implements WordInspection {}

    record Rejected(WordRejection reason) implements WordInspection {}
}
