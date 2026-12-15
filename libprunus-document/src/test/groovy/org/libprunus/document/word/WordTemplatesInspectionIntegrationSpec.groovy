package org.libprunus.document.word

import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.template.WordTemplates
import spock.lang.Specification

class WordTemplatesInspectionIntegrationSpec extends Specification {
    def 'thread interruption cancels inspection of a valid template and preserves the flag'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{name}}').build()
        Thread.currentThread().interrupt()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        verifyAll {
            result == new WordInspection.Cancelled()
            !(result instanceof WordInspection.Declared)
            Thread.currentThread().isInterrupted()
        }

        cleanup:
        Thread.interrupted()
    }

    def 'the same template is inspected to its declared fields when the thread is not interrupted'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{name}}').build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        verifyAll {
            result instanceof WordInspection.Declared
            result.fields()*.name() == ['name']
            !Thread.currentThread().isInterrupted()
        }
    }
}
