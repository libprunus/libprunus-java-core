package org.libprunus.document.word.fixture

import org.libprunus.document.word.structure.WordStory
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHdrFtr

enum PageKind {
    DEFAULT(STHdrFtr.DEFAULT, WordStory.HEADER_DEFAULT, WordStory.FOOTER_DEFAULT),
    FIRST(STHdrFtr.FIRST, WordStory.HEADER_FIRST, WordStory.FOOTER_FIRST),
    EVEN(STHdrFtr.EVEN, WordStory.HEADER_EVEN, WordStory.FOOTER_EVEN)

    final STHdrFtr.Enum reference
    final WordStory headerStory
    final WordStory footerStory

    PageKind(STHdrFtr.Enum reference, WordStory headerStory, WordStory footerStory) {
        this.reference = reference
        this.headerStory = headerStory
        this.footerStory = footerStory
    }
}
