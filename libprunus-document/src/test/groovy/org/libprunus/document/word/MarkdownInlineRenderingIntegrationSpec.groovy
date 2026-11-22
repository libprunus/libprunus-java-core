package org.libprunus.document.word

import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.MarkdownBases
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordReadback
import spock.lang.Specification

class MarkdownInlineRenderingIntegrationSpec extends Specification {

    def 'emphasis strong and strikethrough set the matching run formatting and only on their own text'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [expectedText]
            result.propertyValuesOver(0, needle, 'formatting') == [expectedFormatting]
        }

        where:
        [path, markdown, expectedText, needle, expectedFormatting] << RenderPath.withEachPath([
            ['*a* b', 'a b', 'a', 'italic'],
            ['_a_ b', 'a b', 'a', 'italic'],
            ['**a** b', 'a b', 'a', 'bold'],
            ['__a__ b', 'a b', 'a', 'bold'],
            ['~~a~~ b', 'a b', 'a', 'strike'],
            ['~a~ b', 'a b', 'a', 'strike'],
            ['***a*** b', 'a b', 'a', 'bold+italic'],
            ['**a *b* c**', 'a b c', 'b', 'bold+italic'],
            ['*a* b', 'a b', ' b', 'plain'],
            ['~a~ b', 'a b', ' b', 'plain']
        ])
    }

    def 'inline code is a monospace run when the template has no code character style'() {
        when:
        WordReadback result = path.render('Use `run()` now')

        then:
        verifyAll {
            result.bodyTexts() == ['Use run() now']
            result.propertyValuesOver(0, 'run()', 'font') == ['Consolas']
            result.propertyValuesOver(0, 'Use ', 'font') == ['-']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'inline code takes the character style named HTML Code when the template has it'() {
        when:
        WordReadback result = RenderPath.fill('Use `run()` now', MarkdownBases.styled())

        then:
        verifyAll {
            result.bodyTexts() == ['Use run() now']
            result.propertyValuesOver(0, 'run()', 'characterStyleName') == ['HTML Code']
            result.propertyValuesOver(0, 'Use ', 'characterStyleName') == ['-']
        }
    }

    def 'an image is its alt text alone and its address and title are written nowhere and nothing is fetched'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [expectedText]
            result.body[0].hyperlinks == []
            OutputPackage.hyperlinks(result.bytes).isEmpty()
            OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP).isEmpty()
            OutputPackage.entryNames(result.bytes).contains('word/document.xml')
            OutputPackage.entryNames(result.bytes).every { !it.startsWith('word/media/') }
            !OutputPackage.allText(result.bytes).contains('example.org')
            !OutputPackage.allText(result.bytes).contains('north entrance')
        }

        where:
        [path, markdown, expectedText] << RenderPath.withEachPath([
            ['before ![site map](https://example.org/map.png) after', 'before site map after'],
            ['![site map](https://example.org/map.png "north entrance")', 'site map'],
            ['![site *map*](https://example.org/map.png)', 'site map'],
            ['a ![](https://example.org/map.png) b', 'a  b'],
            ['![site\nmap](https://example.org/map.png)', 'site map'],
            ['![site map][map]\n\n[map]: https://example.org/map.png "north entrance"', 'site map']
        ])
    }

    def 'raw html inline or block is literal text and sets no formatting'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [markdown]
            result.body[0].runs*.formatting.toSet() == ['plain'] as Set
        }

        where:
        [path, markdown] << RenderPath.withEachPath([
            ['a <b>x</b> c'],
            ['a <i>x</i> <br> c'],
            ['a <!-- note --> b'],
            ['<div>text</div>'],
            ['<!-- note -->']
        ])
    }

    def 'a soft line break is a space and a hard line break stays a line break'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [expectedText]
            result.body[0].breaks == expectedBreaks
        }

        where:
        [path, markdown, expectedText, expectedBreaks] << RenderPath.withEachPath([
            ['a\nb', 'a b', 0],
            ['a\r\nb\rc', 'a b c', 0],
            ['a \nb', 'a b', 0],
            ['a\n   b', 'a b', 0],
            ['*a\nb*', 'a b', 0],
            ['a  \nb', 'a\nb', 1],
            ['a\\\nb', 'a\nb', 1],
            ['a  \r\nb', 'a\nb', 1],
            ['a\nb  \nc', 'a b\nc', 1]
        ])
    }

    def 'a soft line break inside a quote or a list item is a space too'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [expectedText]
            result.body[0].breaks == 0
        }

        where:
        [path, markdown, expectedText] << RenderPath.withEachPath([
            ['> a\n> b', 'a b'],
            ['- a\n  b', 'a b'],
            ['1. a\n   b', 'a b']
        ])
    }

    def 'a line break of any kind in text that is written as it stands is one line break'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [expectedText]
            result.body[0].breaks == expectedBreaks
        }

        where:
        [path, markdown, expectedText, expectedBreaks] << RenderPath.withEachPath([
            ['a <span\r\nclass="x"> b', 'a <span\nclass="x"> b', 1],
            ['a <span\rclass="x"> b', 'a <span\nclass="x"> b', 1]
        ])
    }
}
