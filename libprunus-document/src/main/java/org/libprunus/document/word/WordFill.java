package org.libprunus.document.word;

import org.libprunus.document.template.RefusedMarker;
import org.libprunus.document.template.TemplateRefusal;

public sealed interface WordFill {
    record Filled() implements WordFill {}

    /**
     * Values the template cannot take.
     *
     * @param reason what is wrong
     * @param value the display path of the first offending value, {@code name} or {@code part[index].field}
     */
    record Unfilled(WordValueRefusal reason, String value) implements WordFill {}

    /**
     * A template whose placeholders do not parse.
     *
     * @param reason what is wrong
     * @param marker the names the offending marker gives
     * @param location where the offending paragraph sits
     */
    record Refused(TemplateRefusal reason, RefusedMarker marker, WordLocation location) implements WordFill {}

    record Misplaced(WordPlacementRefusal reason, WordLocation location) implements WordFill {}

    record Rejected(WordRejection reason) implements WordFill {}
}
