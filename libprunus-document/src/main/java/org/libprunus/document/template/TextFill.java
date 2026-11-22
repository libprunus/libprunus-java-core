package org.libprunus.document.template;

public sealed interface TextFill {
    record Filled(String text) implements TextFill {}

    /** A filled text whose UTF-8 encoding would exceed {@code maximumOutputBytes}; nothing is rendered. */
    record TooLarge() implements TextFill {}

    /**
     * Values that do not match the template's fields.
     *
     * @param reason what is wrong
     * @param value the display path of the first offending value, {@code name} or {@code part[index].field}
     */
    record Unfilled(TemplateValueMismatch reason, String value) implements TextFill {}

    /**
     * A template that does not parse.
     *
     * @param reason what is wrong
     * @param marker the names the offending marker gives
     * @param line the 1-based line of the offending marker
     * @param column the 1-based column, in UTF-16 chars, of the offending marker
     */
    record Refused(TemplateRefusal reason, RefusedMarker marker, int line, int column) implements TextFill {}
}
