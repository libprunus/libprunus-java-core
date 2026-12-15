package org.libprunus.document.word.template

import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.inspection.WordPlacementRefusal
import org.libprunus.document.word.structure.WordLocation
import org.libprunus.document.word.structure.WordStory
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.template.fixture.FillRun
import spock.lang.Specification

class WordTemplatesNoteLocationIntegrationSpec extends Specification {

    private static byte[] notes(String second, String third) {
        WordTemplateBuilder.template()
                .paragraph('Body {{who}}')
                .noteSeparators()
                .footnote('first')
                .untypedFootnote(second)
                .footnote(third)
                .build()
    }

    def 'a footnote without a type is a user note located at its position and later notes do not shift'() {
        given:
        byte[] template = notes(second, third)

        when:
        WordInspection inspected = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())
        FillRun run = FillRun.of(template, [who: 'Nora'])

        then:
        WordLocation location = Locations.at(WordStory.FOOTNOTE, number, 1)
        verifyAll {
            inspected == new WordInspection.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, location)
            run.result == new WordFill.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, location)
            run.bytes.length == 0
        }

        where:
        second   | third     || number
        '{{x}}'  | 'plain'   || 2
        'plain'  | '{{y}}'   || 3
    }
}
