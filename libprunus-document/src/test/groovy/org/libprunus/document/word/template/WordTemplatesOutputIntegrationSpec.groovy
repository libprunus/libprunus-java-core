package org.libprunus.document.word.template

import java.security.MessageDigest
import java.time.LocalDateTime
import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.ConversionRun
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.template.fixture.EmbeddedTemplates
import org.libprunus.document.word.template.fixture.FillRun
import spock.lang.Specification

class WordTemplatesOutputIntegrationSpec extends Specification {
    private static final LocalDateTime FIXED_ENTRY_TIME = LocalDateTime.of(1980, 1, 1, 0, 0)
    private static final String TEMPLATE_CREATED = '2020-01-02T03:04:05Z'
    private static final String TEMPLATE_MODIFIED = '2021-02-03T04:05:06Z'
    private static final String MARKDOWN = '# Summary\n\n*good* notes and a [link](https://example.org/notes)'

    private static String digest(byte[] bytes) {
        MessageDigest.getInstance('SHA-256').digest(bytes).encodeHex().toString()
    }

    def 'a fill within the limits returns filled and the document holds the values'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Dear {{name}}').build()

        when:
        FillRun run = FillRun.of(template, [name: 'Nora'])

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            run.readback().bodyTexts() == ['Dear Nora']
        }
    }

    def 'an embedded package survives a fill byte for byte and the document is filled around it'() {
        given:
        byte[] template = EmbeddedTemplates.withWorkbook()

        when:
        FillRun run = FillRun.of(template, [name: 'Nora'])

        then:
        byte[] embedded = OutputPackage.entryBytes(run.bytes, EmbeddedTemplates.ENTRY_PATH)
        verifyAll {
            run.result instanceof WordFill.Filled
            run.readback().bodyTexts() == ['Notes Nora']
            embedded != null
            embedded.length > 0
            digest(embedded) == digest(OutputPackage.entryBytes(template, EmbeddedTemplates.ENTRY_PATH))
            digest(embedded) == digest(EmbeddedTemplates.WORKBOOK)
        }
    }

    def 'a fill writes every zip entry at one fixed time, keeps the creation and modification times of its template and gives equal bytes twice'() {
        given:
        byte[] template = BaseTemplates.withMetadata('Dear {{name}}', false)

        when:
        byte[] first = FillRun.of(template, [name: 'Nora']).bytes
        byte[] second = FillRun.of(template, [name: 'Nora']).bytes

        then:
        String core = OutputPackage.coreXml(first)
        verifyAll {
            !OutputPackage.entryTimes(first).isEmpty()
            OutputPackage.entryTimes(first).every { it == FIXED_ENTRY_TIME }
            core.contains(TEMPLATE_CREATED)
            core.contains(TEMPLATE_MODIFIED)
            digest(first) == digest(second)
        }
    }

    def 'a conversion writes every zip entry at one fixed time, writes no creation or modification time and gives equal bytes twice'() {
        when:
        byte[] first = ConversionRun.of(MARKDOWN).bytes
        byte[] second = ConversionRun.of(MARKDOWN).bytes

        then:
        String core = OutputPackage.coreXml(first)
        verifyAll {
            !OutputPackage.entryTimes(first).isEmpty()
            OutputPackage.entryTimes(first).every { it == FIXED_ENTRY_TIME }
            !core.contains('created')
            !core.contains('modified')
            digest(first) == digest(second)
        }
    }
}
