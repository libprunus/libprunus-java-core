package org.libprunus.document.word

import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.word.fixture.ConversionRun
import org.libprunus.document.word.fixture.IllegalCharacters
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.markdown.WordConversion
import org.libprunus.document.word.markdown.fixture.MarkdownShapes
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class WordDocumentsIntegrationSpec extends Specification {
    private static final List<List<Object>> NESTED_ROWS = [
        [NestedShape.QUOTES, ['item0']],
        [NestedShape.BULLET_LISTS, MarkdownShapes.texts(2)],
        [NestedShape.QUOTES_AND_LISTS, ['item0']],
        [NestedShape.LISTS_AND_QUOTES, ['item0']]
    ]

    def 'a blank document holds exactly the rendered markdown'() {
        when:
        ConversionRun run = ConversionRun.of('# Summary notes\n\nNotes stay valid in **full**.')

        then:
        WordReadback result = run.readback()
        verifyAll {
            run.result == new WordConversion.Converted()
            result.bodyTexts() == ['Summary notes', 'Notes stay valid in full.']
            result.bodyStyleNames() == ['heading 1', null]
            result.propertyValuesOver(1, 'full', 'formatting') == ['bold']
            result.tables.isEmpty()
        }
    }

    def 'markdown of exactly the character limit is rendered'() {
        when:
        ConversionRun run = ConversionRun.of('x' * 20, WordLimitsBuilder.limits(maximumValueCharacters: 20))

        then:
        verifyAll {
            run.result == new WordConversion.Converted()
            run.readback().bodyTexts() == ['x' * 20]
        }
    }

    def 'markdown one character over the limit is returned as too long and nothing is written'() {
        when:
        ConversionRun run = ConversionRun.of('x' * 21, WordLimitsBuilder.limits(maximumValueCharacters: 20))

        then:
        verifyAll {
            run.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            run.bytes.length == 0
        }
    }

    def 'markdown nested up to the limit is rendered'() {
        when:
        ConversionRun run = ConversionRun.of(shape.markdown(2), WordLimitsBuilder.limits(maximumNesting: 2))

        then:
        verifyAll {
            run.result == new WordConversion.Converted()
            run.readback().bodyTexts() == expectedTexts
        }

        where:
        [shape, expectedTexts] << NESTED_ROWS
    }

    def 'markdown nested one level past the limit is returned as too deep and nothing is written'() {
        when:
        ConversionRun run = ConversionRun.of(shape.markdown(3), WordLimitsBuilder.limits(maximumNesting: 2))

        then:
        verifyAll {
            run.result == new WordConversion.Unconverted(WordValueRefusal.NESTING_TOO_DEEP)
            run.bytes.length == 0
        }

        where:
        shape << [NestedShape.QUOTES, NestedShape.BULLET_LISTS, NestedShape.QUOTES_AND_LISTS, NestedShape.LISTS_AND_QUOTES]
    }

    def 'markdown holding a character Word cannot store is returned as unstorable and nothing is written'() {
        when:
        ConversionRun run = ConversionRun.of("good ${IllegalCharacters.character(illegal)} code".toString())

        then:
        verifyAll {
            run.result == new WordConversion.Unconverted(WordValueRefusal.UNSTORABLE_CHARACTER)
            run.bytes.length == 0
        }

        where:
        illegal << IllegalCharacters.ILLEGAL
    }

    def 'markdown with a tab and a surrogate pair is rendered'() {
        given:
        String emoji = '😀'

        when:
        ConversionRun run = ConversionRun.of("good\t${emoji} code".toString())

        then:
        verifyAll {
            run.result == new WordConversion.Converted()
            run.readback().bodyTexts() == ["good\t${emoji} code".toString()]
        }
    }
}
