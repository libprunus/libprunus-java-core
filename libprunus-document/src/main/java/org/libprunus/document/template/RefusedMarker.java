package org.libprunus.document.template;

/** The marker a refusal is about, by the names the template gives. */
public sealed interface RefusedMarker {
    /** A marker whose name cannot be read: empty, too long, holding an invalid character, or never closed. */
    record Unnamed() implements RefusedMarker {}

    record Named(String name) implements RefusedMarker {}

    /**
     * A marker refused while a part is open.
     *
     * @param name the refused marker's name
     * @param openPart the name of the part still open
     */
    record InOpenPart(String name, String openPart) implements RefusedMarker {}
}
