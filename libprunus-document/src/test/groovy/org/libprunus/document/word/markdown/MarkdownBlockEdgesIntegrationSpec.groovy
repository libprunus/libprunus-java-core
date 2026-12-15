package org.libprunus.document.word.markdown

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.template.WordTemplates
import spock.lang.Specification

class MarkdownBlockEdgesIntegrationSpec extends Specification {
    private static final String BYTE_ORDER_MARK = String.valueOf((char) 0xFEFF)

    def 'an indented code block keeps its lines in monospace and a blank line inside code is an empty paragraph'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == expectedTexts
            result.bodyStyleNames().toSet() == ['HTML Preformatted'] as Set
        }

        where:
        [path, markdown, expectedTexts] << RenderPath.withEachPath([
            ['    one\n    two', ['one', 'two']],
            ['```\none\n\ntwo\n```', ['one', '', 'two']]
        ])
    }

    def 'the info string of a fenced code block is not written'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == ['code']
            result.bodyStyleNames().toSet() == ['HTML Preformatted'] as Set
        }

        where:
        [path, markdown] << RenderPath.withEachPath([
            ['```java\ncode\n```'],
            ['```java   title="Example.java"  \ncode\n```'],
            ['~~~ {.example}\ncode\n~~~'],
            ['```\ncode\n```']
        ])
    }

    def 'a multiline raw HTML block contributes neither visible text nor line breaks'() {
        when:
        WordReadback result = path.render('<div>\ntext\n</div>')

        then:
        verifyAll {
            result.bodyTexts() == ['']
            result.body[0].breaks == 0
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a link reference definition produces no output wherever it stands'() {
        when:
        WordReadback result = path.render('[first]: https://example.org/first\n\n# Heading\n\n> [second]: <https://example.org/second> "tip"\n>\n> quoted\n\n- [third]: https://example.org/third\n\n  item')

        then:
        verifyAll {
            result.bodyTexts() == ['Heading', 'quoted', 'item']
            result.body[1].indentLeft > 0
            result.body[2].numbering != null
            !OutputPackage.allText(result.bytes).contains('example.org')
            !OutputPackage.allText(result.bytes).contains('[first]')
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'cells of a row past the columns of the header are ignored'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        result.tableTexts() == [expectedRows]

        where:
        [path, markdown, expectedRows] << RenderPath.withEachPath([
            ['| a |\n|---|\n| b | c |', [['a'], ['b']]],
            ['| a |\n|---|\n| b | *c* | d \\| e |\n| f |', [['a'], ['b'], ['f']]],
            ['| a | b |\n|---|---|\n| c |', [['a', 'b'], ['c', '']]],
            ['| a | b |\n|---|---|\n| c \\| d | e | f |', [['a', 'b'], ['c | d', 'e']]],
            ['a | b\n-|-\nc | d | e | f |', [['a', 'b'], ['c', 'd']]],
            ['| a |\n|---|\n| b || c |', [['a'], ['b']]],
            ['| a |\n|---|\n  | b | c |  ', [['a'], ['b']]]
        ])
    }

    def 'a line directly after a table continues it as a row unless it begins another block'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.tableTexts() == [expectedRows]
            result.bodyTexts().findAll { !it.isEmpty() } == expectedParagraphs
        }

        where:
        [path, markdown, expectedRows, expectedParagraphs] << RenderPath.withEachPath([
            ['| a |\n|---|\n| b |\ntext', [['a'], ['b'], ['text']], []],
            ['| a |\n|---|\n| b |\ntext | x', [['a'], ['b'], ['text']], []],
            ['| a |\n|---|\n| b |\n# Heading', [['a'], ['b']], ['Heading']],
            ['| a |\n|---|\n| b |\n> quote', [['a'], ['b']], ['quote']],
            ['| a |\n|---|\n\ntext', [['a']], ['text']]
        ])
    }

    def 'a line holding only a pipe after a table ends the table and is a paragraph of its own'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.tableTexts() == [[['a'], ['b']]]
            result.bodyTexts().findAll { !it.isEmpty() } == ['|']
        }

        where:
        [path, markdown] << RenderPath.withEachPath([
            ['| a |\n|---|\n| b |\n|'],
            ['| a |\n|---|\n| b |\n  |  ']
        ])
    }

    def 'a struck-through word in a table cell is struck through'() {
        when:
        WordReadback result = path.render('| a | b |\n|---|---|\n| c | ~~d~~ |')

        then:
        verifyAll {
            result.tableTexts()[0] == [['a', 'b'], ['c', 'd']]
            result.tables[0][1][1][0].runs*.formatting == ['strike']
            result.tables[0][1][0][0].runs*.formatting == ['plain']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a lone pipe after a blank line stays a paragraph beside the table'() {
        when:
        WordReadback result = path.render('| a |\n|---|\n\n|')

        then:
        verifyAll {
            result.tableTexts() == [[['a']]]
            result.bodyTexts() == ['|']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a value holding only definitions leaves the same paragraphs as an empty value does'() {
        given:
        WordReadback empty = path.render('')
        assert !empty.body.isEmpty()

        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.body.size() == empty.body.size()
            result.bodyTexts() == empty.bodyTexts()
            result.bodyOutline == empty.bodyOutline
            result.tables.isEmpty()
            OutputPackage.hyperlinks(result.bytes).isEmpty()
            OutputPackage.footnoteReferenceIds(result.bytes).isEmpty()
            !OutputPackage.allText(result.bytes).contains('example.org')
        }

        where:
        [path, markdown] << RenderPath.withEachPath([
            ['[first]: https://example.org/first'],
            ['[first]: https://example.org/first\n\n[second]: https://example.org/second "tip"'],
            ['[^1]: Unused note.']
        ])
    }

    def 'a code block without lines is one empty paragraph'() {
        when:
        WordReadback result = path.render('```\n```')

        then:
        result.bodyTexts() == ['']

        where:
        path << RenderPath.values().toList()
    }

    def 'a heading without text is an empty paragraph in the heading style'() {
        when:
        WordReadback result = path.render('#\n\nafter')

        then:
        verifyAll {
            result.bodyTexts() == ['', 'after']
            result.body[0].styleName == 'heading 1'
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'empty markdown leaves one empty paragraph'() {
        when:
        WordReadback result = path.render('')

        then:
        result.bodyTexts() == ['']

        where:
        path << RenderPath.values().toList()
    }

    def 'an empty inline value in the middle of a paragraph leaves the text around it'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Label: {{note}}!').build()
        ByteArrayOutputStream out = new ByteArrayOutputStream()

        when:
        WordTemplates.fill(new ByteArrayInputStream(template), TemplateValues.builder().markdown('note', '').build(),
                WordLimitsBuilder.limits(), out)

        then:
        WordReadback.of(out.toByteArray()).bodyTexts() == ['Label: !']
    }

    def 'three dashes opening the value are a thematic break and no front matter is set apart so the lines after them are read as markdown'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == expectedTexts
            result.bodyStyleNames() == expectedStyles
            result.body*.bottomBorder == expectedRules
            result.body*.runs.flatten()*.font.count { it == 'Consolas' } == 0
        }

        where:
        [path, markdown, expectedTexts, expectedStyles, expectedRules] << RenderPath.withEachPath([
            ['---\ntitle: alpha\n---\n# Heading', ['', 'title: alpha', 'Heading'], [null, 'heading 2', 'heading 1'], [true, false, false]],
            ['---\r\ntitle: alpha\r\n---\r\ntext', ['', 'title: alpha', 'text'], [null, 'heading 2', null], [true, false, false]],
            ['---\n---\ntext', ['', '', 'text'], [null, null, null], [true, true, false]],
            ['---\ntitle: alpha', ['', 'title: alpha'], [null, null], [true, false]]
        ])
    }

    def 'text over a line of three dashes is a heading even when the dashes come again so no front matter is set apart'() {
        when:
        WordReadback result = path.render('text\n---\nmore\n---')

        then:
        verifyAll {
            result.bodyTexts() == ['text', 'more']
            result.bodyStyleNames() == ['heading 2', 'heading 2']
            result.body*.bottomBorder == [false, false]
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a leading byte order mark is dropped before parsing so the markdown after it keeps its meaning'() {
        when:
        WordReadback result = path.render(BYTE_ORDER_MARK + markdown)

        then:
        verifyAll {
            result.bodyTexts() == expectedTexts
            result.bodyStyleNames() == expectedStyles
            result.body*.numbering.collect { it != null } == expectedNumbered
            !result.bodyTexts().any { it.contains(BYTE_ORDER_MARK) }
        }

        where:
        [path, markdown, expectedTexts, expectedStyles, expectedNumbered] << RenderPath.withEachPath([
            ['# Heading', ['Heading'], ['heading 1'], [false]],
            ['- item', ['item'], ['List Paragraph'], [true]],
            ['plain text', ['plain text'], [null], [false]],
            ['', [''], [null], [false]]
        ])
    }

    def 'a byte order mark inside a paragraph is text'() {
        when:
        WordReadback result = path.render('a' + BYTE_ORDER_MARK + 'b')

        then:
        result.bodyTexts() == ['a' + BYTE_ORDER_MARK + 'b']

        where:
        path << RenderPath.values().toList()
    }

    def 'a byte order mark opening a later paragraph is text'() {
        when:
        WordReadback result = path.render('first\n\n' + BYTE_ORDER_MARK + 'second')

        then:
        result.bodyTexts() == ['first', BYTE_ORDER_MARK + 'second']

        where:
        path << RenderPath.values().toList()
    }

    def 'only the first of two leading byte order marks is dropped and the second is text'() {
        when:
        WordReadback result = path.render(BYTE_ORDER_MARK + BYTE_ORDER_MARK + markdown)

        then:
        verifyAll {
            result.bodyTexts() == [BYTE_ORDER_MARK + expectedText]
            result.bodyStyleNames() == [null]
        }

        where:
        [path, markdown, expectedText] << RenderPath.withEachPath([
            ['text', 'text'],
            ['# Heading', '# Heading']
        ])
    }
}
