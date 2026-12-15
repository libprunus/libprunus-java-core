package org.libprunus.document.word.template.fixture

import org.libprunus.document.word.fixture.SentinelXml
import org.libprunus.document.word.fixture.WordTemplateBuilder

enum SpanContent {
    TAB('<w:r><w:tab/></w:r>', true),
    LINE_BREAK('<w:r><w:br/></w:r>', true),
    DRAWING('<w:r><w:drawing/></w:r>', true),
    FOOTNOTE_REFERENCE('<w:r><w:footnoteReference w:id="2"/></w:r>', true),
    RENDERED_PAGE_BREAK('<w:r><w:lastRenderedPageBreak/></w:r>', false)

    final String xml
    final boolean enclosed

    SpanContent(String xml, boolean enclosed) {
        this.xml = xml
        this.enclosed = enclosed
    }

    static List<SpanContent> enclosing() {
        values().findAll { it.enclosed }
    }

    static List<SpanContent> harmless() {
        values().findAll { !it.enclosed }
    }

    byte[] insideMarker() {
        SentinelXml.replaceRun(WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{na', SentinelXml.SENTINEL, 'me}} y')
                .build(), xml)
    }
}
