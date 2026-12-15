package org.libprunus.document.template.syntax;

public sealed interface TemplateSegment {
    int start();

    int end();

    /**
     * Text outside any marker.
     *
     * @param text the text with every <code>\{{</code> escape resolved
     * @param start the offset in the scanned text where the segment starts
     * @param end the offset just past the segment
     */
    record Literal(String text, int start, int end) implements TemplateSegment {}

    record Marker(Kind kind, String name, int start, int end) implements TemplateSegment {}

    enum Kind {
        TEXT,
        PART_START,
        PART_END,
        SCALAR_LIST
    }
}
