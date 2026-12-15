package org.libprunus.document.word.template.fixture

import org.libprunus.document.word.fixture.SpreadsheetFixture
import org.libprunus.document.word.fixture.WordTemplateBuilder

final class EmbeddedTemplates {
    static final String ENTRY_NAME = 'Workbook1.xlsx'
    static final String ENTRY_PATH = 'word/embeddings/' + ENTRY_NAME
    static final byte[] WORKBOOK = SpreadsheetFixture.workbook()

    private EmbeddedTemplates() {}

    static byte[] withWorkbook() {
        WordTemplateBuilder.template()
                .paragraph('Notes {{name}}')
                .embeddedPackage(ENTRY_NAME, WORKBOOK)
                .build()
    }
}
