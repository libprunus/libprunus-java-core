package org.libprunus.document.word.template

import static org.libprunus.document.word.structure.fixture.Locations.body

import org.libprunus.document.template.PlacedField
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.inspection.WordRejection
import org.libprunus.document.word.inspection.fixture.DeepTemplates
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.NestedControls
import spock.lang.Specification
import spock.lang.Timeout

@Timeout(120)
class WordTemplatesDeepNestingIntegrationSpec extends Specification {
    private static final WordLimits RAISED_BYTE_LIMITS = WordLimitsBuilder.limits(
            maximumTemplateBytes: 20_000_000L, maximumExpandedBytes: 200_000_000L)
    private static final int MODERATE_DEPTH = 20

    def 'block content controls nested at a moderate depth are inspected and filled'() {
        given:
        byte[] template = DeepTemplates.nestedControls(MODERATE_DEPTH, text)

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), RAISED_BYTE_LIMITS)
        FillRun run = FillRun.of(template, texts, RAISED_BYTE_LIMITS)

        then:
        String xml = OutputPackage.documentXml(run.bytes)
        verifyAll {
            inspected == new WordInspection.Declared(fields)
            run.result instanceof WordFill.Filled
            xml.count('<w:sdt>') == MODERATE_DEPTH
            xml.contains(expectedText)
            !xml.contains('{{')
        }

        where:
        text       | fields                                      | texts          || expectedText
        '{{name}}' | [new PlacedField.Text('name', [body(2)])] | [name: 'Nora'] || 'Nora'
        'plain'    | []                                          | [:]            || 'plain'
    }

    def 'block content controls nested very deeply are returned as too complex without exhausting the stack and nothing is written'() {
        given:
        byte[] template = DeepTemplates.nestedControls(NestedControls.DEPTH, text)

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), RAISED_BYTE_LIMITS)
        FillRun run = FillRun.of(template, texts, RAISED_BYTE_LIMITS)

        then:
        verifyAll {
            inspected == new WordInspection.Rejected(WordRejection.TOO_COMPLEX)
            run.result == new WordFill.Rejected(WordRejection.TOO_COMPLEX)
            run.bytes.length == 0
        }

        where:
        text       | texts
        '{{name}}' | [name: 'Nora']
        'plain'    | [:]
    }

    def 'a document part reaching exactly the depth the document parser accepts is inspected and filled'() {
        given:
        byte[] template = DeepTemplates.reachingElementDepth(DeepTemplates.PARSER_DEPTH_CEILING, 'plain')

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), RAISED_BYTE_LIMITS)
        FillRun run = FillRun.of(template, [:], RAISED_BYTE_LIMITS)

        then:
        verifyAll {
            inspected == new WordInspection.Declared([])
            run.result == new WordFill.Filled()
            OutputPackage.documentXml(run.bytes).contains('plain')
        }
    }

    def 'a document part one level deeper than the depth the document parser accepts is returned as too complex and nothing is written'() {
        given:
        byte[] template = DeepTemplates.reachingElementDepth(DeepTemplates.PARSER_DEPTH_CEILING + 1, 'plain')

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), RAISED_BYTE_LIMITS)
        FillRun run = FillRun.of(template, [:], RAISED_BYTE_LIMITS)

        then:
        verifyAll {
            inspected == new WordInspection.Rejected(WordRejection.TOO_COMPLEX)
            run.result == new WordFill.Rejected(WordRejection.TOO_COMPLEX)
            run.bytes.length == 0
        }
    }
}
