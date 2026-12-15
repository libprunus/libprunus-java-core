package org.libprunus.document.word.template.fixture

import org.libprunus.document.word.fixture.SentinelXml
import org.libprunus.document.word.fixture.WordTemplateBuilder

enum BlockContainerPlace {
    BODY(3),
    CELL(3)

    final int hostParagraph

    BlockContainerPlace(int hostParagraph) {
        this.hostParagraph = hostParagraph
    }

    byte[] template(String after) {
        WordTemplateBuilder builder = WordTemplateBuilder.template().paragraph('Intro')
        switch (this) {
            case BODY:
                return builder.paragraph('Before {{who}}').paragraph(SentinelXml.SENTINEL).paragraph(after).build()
            case CELL:
                return builder.table([['Before {{who}}', [SentinelXml.SENTINEL, after]]]).build()
        }
    }

    static String xml(String text) {
        '<w:customXml w:element="section"><w:p><w:r><w:t>' + text + '</w:t></w:r></w:p></w:customXml>'
    }
}
