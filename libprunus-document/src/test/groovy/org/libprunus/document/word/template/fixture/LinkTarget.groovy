package org.libprunus.document.word.template.fixture

import org.libprunus.document.word.fixture.WordTemplateBuilder

enum LinkTarget {
    RELATIONSHIP('hyperlinkParagraph'),
    ANCHOR('anchorHyperlinkParagraph')

    final String builderMethod

    LinkTarget(String builderMethod) {
        this.builderMethod = builderMethod
    }

    WordTemplateBuilder paragraph(WordTemplateBuilder builder, String before, Object linkRuns, String after) {
        builder."$builderMethod"(before, linkRuns, after)
    }
}
