package org.libprunus.document.word.template.fixture

enum MarkerRow {
    START(1, 2),
    END(5, 6)

    final int markerParagraph
    final int paragraphOrdinal

    MarkerRow(int markerParagraph, int paragraphOrdinal) {
        this.markerParagraph = markerParagraph
        this.paragraphOrdinal = paragraphOrdinal
    }
}
