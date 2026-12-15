package org.libprunus.document.word.template

import static org.libprunus.document.word.structure.fixture.Locations.body

import org.libprunus.document.template.PlacedField
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.inspection.WordPlacementRefusal
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.SpanContent
import spock.lang.Specification

class WordTemplatesMarkerSpanIntegrationSpec extends Specification {

    def 'a placeholder whose span covers a run child that is not text is misplaced as enclosing content and nothing is written'() {
        given:
        byte[] template = content.insideMarker()

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())
        FillRun run = FillRun.of(template, [name: 'Nora'])

        then:
        verifyAll {
            inspected == new WordInspection.Misplaced(WordPlacementRefusal.MARKER_ENCLOSES_CONTENT, Locations.body(2))
            run.result == new WordFill.Misplaced(WordPlacementRefusal.MARKER_ENCLOSES_CONTENT, Locations.body(2))
            run.bytes.length == 0
        }

        where:
        content << SpanContent.enclosing()
    }

    def 'a placeholder whose span covers only a rendered page break mark is declared and filled'() {
        given:
        byte[] template = content.insideMarker()

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())
        FillRun run = FillRun.of(template, [name: 'Nora'])

        then:
        verifyAll {
            inspected == new WordInspection.Declared([new PlacedField.Text('name', [body(2)])])
            run.result instanceof WordFill.Filled
            run.readback().bodyTexts() == ['Intro', 'Nora y']
        }

        where:
        content << SpanContent.harmless()
    }
}
