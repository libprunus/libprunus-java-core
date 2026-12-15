package org.libprunus.document.word.template

import org.apache.poi.openxml4j.util.ZipSecureFile
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.template.fixture.FillRun
import spock.lang.Specification

class WordTemplatesZipSecureFileIntegrationSpec extends Specification {
    private static Map<String, Object> globalSettings() {
        [
            minimumInflateRatio: ZipSecureFile.minInflateRatio,
            maximumEntrySize: ZipSecureFile.maxEntrySize,
            maximumTextSize: ZipSecureFile.maxTextSize,
            maximumFileCount: ZipSecureFile.maxFileCount,
            graceEntrySize: ZipSecureFile.graceEntrySize
        ]
    }

    def 'inspecting and filling a Word template leave every global zip safety setting of the document library unchanged'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Note {{name}}').build()
        Map<String, Object> before = globalSettings()

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())
        FillRun run = FillRun.of(template, [name: 'value'])

        then:
        verifyAll {
            inspected instanceof WordInspection.Declared
            run.result instanceof WordFill.Filled
            !before.isEmpty()
            globalSettings() == before
        }
    }

    def 'the global zip safety settings read by the guard change when they are set, so the guard cannot pass vacuously'() {
        given:
        Map<String, Object> before = globalSettings()
        long raised = ZipSecureFile.maxEntrySize + 1

        when:
        ZipSecureFile.maxEntrySize = raised

        then:
        verifyAll {
            globalSettings().maximumEntrySize == raised
            globalSettings() != before
        }

        cleanup:
        ZipSecureFile.maxEntrySize = before.maximumEntrySize
    }
}
