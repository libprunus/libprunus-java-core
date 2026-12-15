package org.libprunus.document.word.markdown

import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.markdown.fixture.MarkdownBases
import org.libprunus.document.word.markdown.fixture.MarkdownShapes
import spock.lang.Specification

class MarkdownBlockRenderingIntegrationSpec extends Specification {

    def 'paragraphs become paragraphs in order'() {
        when:
        WordReadback result = path.render('First paragraph.\n\nSecond paragraph.')

        then:
        result.bodyTexts() == ['First paragraph.', 'Second paragraph.']

        where:
        path << RenderPath.values().toList()
    }

    def 'blocks of every kind keep their document order with the style of each paragraph and the empty paragraph of a thematic break'() {
        when:
        WordReadback result = path.render('# Title\n\nIntro text.\n\n- item a\n- item b\n\n> quoted\n\n---\n\nClosing text.')

        then:
        verifyAll {
            result.bodyTexts() == ['Title', 'Intro text.', 'item a', 'item b', 'quoted', '', 'Closing text.']
            result.bodyStyleNames() == ['heading 1', null, 'List Paragraph', 'List Paragraph', 'Quote', null, null]
            result.body*.bottomBorder == [false, false, false, false, false, true, false]
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a heading takes the style named heading with its level'() {
        when:
        WordReadback result = path.render('#' * level + ' Release notes')

        then:
        verifyAll {
            result.bodyTexts() == ['Release notes']
            result.bodyStyleNames() == ["heading ${level}".toString()]
        }

        where:
        [path, level] << RenderPath.withEachPath([[1], [2], [3], [4], [5], [6]])
    }

    def 'a missing heading style is added once however many headings use it'() {
        when:
        WordReadback result = path.render('# One\n\n# Two\n\n## Three')

        then:
        verifyAll {
            result.bodyStyleNames() == ['heading 1', 'heading 1', 'heading 2']
            result.styleCount('heading 1') == 1
            result.styleCount('heading 2') == 1
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'headings use the style found by name in a template whose heading style ids are numbers'() {
        when:
        WordReadback result = RenderPath.fill('# One\n\n## Two', MarkdownBases.localized())

        then:
        verifyAll {
            result.bodyTexts() == ['One', 'Two']
            result.bodyStyleIds() == ['1', '2']
            result.styleCount('heading 1') == 1
            result.styleCount('heading 2') == 1
        }
    }

    def 'a code block installs and uses the preformatted style for every code line'() {
        when:
        WordReadback result = path.render('```\nline one\nline two\n```')

        then:
        verifyAll {
            result.bodyTexts().join('\n').stripTrailing() == 'line one\nline two'
            result.bodyStyleNames().toSet() == ['HTML Preformatted'] as Set
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a code block keeps its lines in the paragraph style named HTML Preformatted when the template has it'() {
        when:
        WordReadback result = RenderPath.fill('```\nline one\nline two\n```', MarkdownBases.styled())

        then:
        verifyAll {
            result.bodyTexts().join('\n').stripTrailing() == 'line one\nline two'
            result.body.findAll { !it.text.isEmpty() }*.styleName.toSet() == ['HTML Preformatted'] as Set
        }
    }

    def 'a block quote takes the paragraph style named Quote when the template has it and the text around does not'() {
        when:
        WordReadback result = RenderPath.fill('before\n\n> a\n>\n> b\n\nafter', MarkdownBases.styled())

        then:
        verifyAll {
            result.bodyTexts() == ['before', 'a', 'b', 'after']
            result.bodyStyleNames() == [null, 'Quote', 'Quote', null]
        }
    }

    def 'a block quote is indented to the left when the template has no quote style and the text around is not'() {
        when:
        WordReadback result = path.render('before\n\n> a\n>\n> b\n\nafter')

        then:
        verifyAll {
            result.bodyTexts() == ['before', 'a', 'b', 'after']
            result.body*.indentLeft.collect { it > 0 } == [false, true, true, false]
            result.bodyStyleNames() == [null, 'Quote', 'Quote', null]
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a bullet list becomes numbered paragraphs of one bullet list at the first level'() {
        when:
        WordReadback result = path.render('- a\n- b')

        then:
        verifyAll {
            result.bodyTexts() == ['a', 'b']
            result.body*.numbering*.format == ['bullet', 'bullet']
            result.body*.numbering*.level == [0, 0]
            result.body*.numbering*.numberId.toSet().size() == 1
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'an ordered list keeps its start number'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == ['a', 'b']
            result.body*.numbering*.format == ['decimal', 'decimal']
            result.body*.numbering*.start == [expectedStart, expectedStart]
            result.body*.numbering*.numberId.toSet().size() == 1
        }

        where:
        [path, markdown, expectedStart] << RenderPath.withEachPath([
            ['1. a\n2. b', 1],
            ['3. a\n4. b', 3],
            ['7) a\n8) b', 7]
        ])
    }

    def 'separate ordered lists are separate numberings so the second starts at its own number'() {
        when:
        WordReadback result = path.render("1. a\n\ntext\n\n${secondStart}. b")

        then:
        verifyAll {
            result.bodyTexts() == ['a', 'text', 'b']
            result.body[1].numbering == null
            result.body[0].numbering.start == 1
            result.body[2].numbering.start == secondStart
            result.body[0].numbering.numberId != result.body[2].numbering.numberId
        }

        where:
        [path, secondStart] << RenderPath.withEachPath([[1], [3]])
    }

    def 'nested lists step the level and mixed lists keep their own format at each level'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == expectedTexts
            result.body*.numbering*.level == expectedLevels
            result.body*.numbering*.format == expectedFormats
        }

        where:
        [path, markdown, expectedTexts, expectedLevels, expectedFormats] << RenderPath.withEachPath([
            [
                '- a\n  - b\n    - c\n- d',
                ['a', 'b', 'c', 'd'],
                [0, 1, 2, 0],
                ['bullet', 'bullet', 'bullet', 'bullet']
            ],
            [
                '- a\n  1. b\n     - c',
                ['a', 'b', 'c'],
                [0, 1, 2],
                ['bullet', 'decimal', 'bullet']
            ]
        ])
    }

    def 'list paragraphs take the style named List Paragraph when the template has it'() {
        when:
        WordReadback result = RenderPath.fill('- a\n- b', MarkdownBases.styled())

        then:
        result.bodyStyleNames() == ['List Paragraph', 'List Paragraph']
    }

    def 'list paragraphs take the installed List Paragraph style'() {
        when:
        WordReadback result = path.render('- a\n- b')

        then:
        result.bodyStyleNames() == ['List Paragraph', 'List Paragraph']

        where:
        path << RenderPath.values().toList()
    }

    def 'task items are bullets whose text starts with the open or the ticked checkbox and a space'() {
        when:
        WordReadback result = path.render('- [ ] buy supplies\n- [x] ship parcels\n- [X] file report')

        then:
        verifyAll {
            result.bodyTexts() == ['☐ buy supplies', '☒ ship parcels', '☒ file report']
            result.body*.numbering*.format == ['bullet', 'bullet', 'bullet']
            !result.bodyTexts().any { it.contains('[') }
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'task items of an ordered list keep their numbering format and take the same checkbox text'() {
        when:
        WordReadback result = path.render('1. [x] done\n2. [ ] open')

        then:
        verifyAll {
            result.bodyTexts() == ['☒ done', '☐ open']
            result.body*.numbering*.format == ['decimal', 'decimal']
            !result.bodyTexts().any { it.contains('[') }
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a task item in a nested list takes its checkbox and the item around it is untouched'() {
        when:
        WordReadback result = path.render('- plain\n  - [x] nested')

        then:
        verifyAll {
            result.bodyTexts() == ['plain', '☒ nested']
            result.body*.numbering*.level == [0, 1]
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a thematic break is an empty paragraph with a bottom border and no other paragraph has one'() {
        when:
        WordReadback result = path.render('a\n\n---\n\nb')

        then:
        verifyAll {
            result.bodyTexts() == ['a', '', 'b']
            result.body*.bottomBorder == [false, true, false]
            result.bodyStyleNames() == [null, null, null]
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a table keeps its header row and body rows and aligns each column'() {
        when:
        WordReadback result = path.render('| h1 | h2 | h3 |\n|:---|:---:|---:|\n| a | b | c |')

        then:
        verifyAll {
            result.tableTexts() == [[['h1', 'h2', 'h3'], ['a', 'b', 'c']]]
            result.tables[0][0].collect { it[0].alignment } == ['LEFT', 'CENTER', 'RIGHT']
            result.tables[0][1].collect { it[0].alignment } == ['LEFT', 'CENTER', 'RIGHT']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a repeating header supplies a paragraph default and preserves explicit strong emphasis'() {
        when:
        WordReadback result = path.render('| h1 | **h2** |\n|---|---|\n| a | b |')

        then:
        verifyAll {
            result.tableRepeatHeaders == [[true, false]]
            result.tables[0][0].collectMany { cell -> cell*.styleName } == ['Table Header', 'Table Header']
            result.tables[0][0].collectMany { cell -> cell*.runs.flatten()*.bold } == [false, true]
            result.tables[0][1].collectMany { cell -> cell*.runs.flatten()*.bold }.toSet() == [false] as Set
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a table sits between the paragraphs around it and takes the style named Table Grid when the template has it'() {
        when:
        WordReadback result = RenderPath.fill('before\n\n| a |\n|---|\n| b |\n\nafter', MarkdownBases.styled())

        then:
        verifyAll {
            result.bodyOutline == ['P:before', 'T', 'P:after']
            result.tableStyleNames == ['Table Grid']
        }
    }

    def 'a bullet list nine levels deep steps the level from zero to eight with a growing indent'() {
        when:
        WordReadback result = path.render(MarkdownShapes.bulletLists(9), WordLimitsBuilder.limits(maximumNesting: 9))

        then:
        List<Integer> indents = result.body.collect { it.numbering.levelIndent ?: it.indentLeft }
        verifyAll {
            result.bodyTexts() == MarkdownShapes.texts(9)
            result.body*.numbering*.level == (0..8).toList()
            result.body*.numbering*.format.toSet() == ['bullet'] as Set
            indents == new TreeSet<>(indents).toList()
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a table uses the installed Table Grid style'() {
        when:
        WordReadback result = path.render('| a |\n|---|\n| b |')

        then:
        result.tableStyleNames == ['Table Grid']

        where:
        path << RenderPath.values().toList()
    }

    def 'a list item that starts with a block quote renders the quote as its first paragraph with the list numbering and no empty paragraph before it'() {
        when:
        WordReadback result = path.render('- > quoted text')

        then:
        verifyAll {
            result.bodyTexts() == ['quoted text']
            result.body*.numbering*.format == ['bullet']
            result.body*.numbering*.level == [0]
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a list item whose first child is a nested list shows its own bullet on an empty paragraph first'() {
        when:
        WordReadback result = path.render('- - nested')

        then:
        verifyAll {
            result.bodyTexts() == ['', 'nested']
            result.body*.numbering*.level == [0, 1]
            result.bodyStyleNames() == ['List Paragraph', 'List Paragraph']
            result.body*.numbering*.format == ['bullet', 'bullet']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a list item whose first child is a table shows its own bullet on an empty paragraph before the table'() {
        when:
        WordReadback result = path.render('- | a |\n  |---|\n  | b |')

        then:
        verifyAll {
            result.bodyOutline.take(2) == ['P:', 'T']
            result.body[0].numbering.level == 0
            result.body[0].numbering.format == 'bullet'
            result.tableTexts() == [[['a'], ['b']]]
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a list item whose first child is a quote opening with a nested list shows its own bullet on an empty paragraph first'() {
        when:
        WordReadback result = path.render('- > - item0')

        then:
        verifyAll {
            result.bodyTexts() == ['', 'item0']
            result.body*.numbering*.level == [0, 1]
            result.body*.numbering*.format == ['bullet', 'bullet']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a list item whose first child is a quote opening with a table shows its own bullet on an empty paragraph before the table'() {
        when:
        WordReadback result = path.render('- > | a |\n  > |---|\n  > | b |')

        then:
        verifyAll {
            result.bodyOutline.take(2) == ['P:', 'T']
            result.body[0].numbering.level == 0
            result.body[0].numbering.format == 'bullet'
            result.tableTexts() == [[['a'], ['b']]]
        }

        where:
        path << RenderPath.values().toList()
    }
}
