package org.libprunus.document.word.template.fixture

import org.libprunus.document.word.fixture.SentinelXml
import org.libprunus.document.word.fixture.WordTemplateBuilder

final class UnsupportedContainerTemplates {
    private UnsupportedContainerTemplates() {}

    static byte[] hosting(UnsupportedContainer container, String text) {
        byte[] docx = WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('Hello {{who}} ', SentinelXml.SENTINEL, '!')
                .build()
        SentinelXml.replaceRun(docx, container.xml(text))
    }

    static byte[] barrier(UnsupportedContainer container) {
        byte[] docx = WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{na', SentinelXml.SENTINEL, 'me}} y')
                .build()
        SentinelXml.replaceRun(docx, container.xml('q'))
    }

    static byte[] blockHosting(BlockContainerPlace place, String text, String after) {
        byte[] docx = place.template(after)
        SentinelXml.replaceParagraph(docx, BlockContainerPlace.xml(text))
    }

    static byte[] markerRowControl(MarkerRow markerRow, String controlText) {
        WordTemplateBuilder builder = WordTemplateBuilder.template()
                .table([['{{#group}}', ''], ['{{name}}', ''], ['{{/group}}', '']])
        builder.controlInCell(markerRow == MarkerRow.START ? 0 : 2, 1, controlText)
        builder.build()
    }
}
