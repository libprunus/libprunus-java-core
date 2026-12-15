package org.libprunus.document.word.markdown

import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.markdown.content.MarkdownNumbering
import spock.lang.Specification

class MarkdownListItemsIntegrationSpec extends Specification {

    def 'the first paragraph of an item that starts with another block carries the number and no empty paragraph is added'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == expectedTexts
            result.body*.numbering*.level == expectedLevels
            result.body*.numbering.collect { it != null } == expectedNumbered
        }

        where:
        [path, markdown, expectedTexts, expectedLevels, expectedNumbered] << RenderPath.withEachPath([
            ['- > quoted text', ['quoted text'], [0], [true]],
            ['- ```\n  one\n  two\n  ```', ['one', 'two'], [0, null], [true, false]]
        ])
    }

    def 'an item that starts with a nested list or a table gets an empty numbered paragraph before it'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == expectedTexts
            result.body*.numbering*.level == expectedLevels
            result.body*.numbering.collect { it != null } == expectedLevels.collect { it != null }
            result.tables.size() == expectedTables
        }

        where:
        [path, markdown, expectedTexts, expectedLevels, expectedTables] << RenderPath.withEachPath([
            ['- - inner', ['', 'inner'], [0, 1], 0],
            ['- > - inner', ['', 'inner'], [0, 1], 0],
            ['- > | a |\n  > |---|\n  > | b |\n- after', ['', '', 'after'], [0, null, 0], 1],
            ['- | a |\n  |---|\n  | b |\n- after', ['', 'after'], [0, 0], 1]
        ])
    }

    def 'an item with nothing in it is an empty numbered paragraph and a checkbox the task syntax does not recognise stays text'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == expectedTexts
            result.body*.numbering.every { it != null }
        }

        where:
        [path, markdown, expectedTexts] << RenderPath.withEachPath([
            ['-\n- b', ['', 'b']],
            ['- [ ]\n- b', ['[ ]', 'b']],
            ['- [x]b\n- c', ['[x]b', 'c']],
            ['- [y] d\n- e', ['[y] d', 'e']]
        ])
    }

    def 'a second paragraph of an item is indented to the text of the item and carries no number'() {
        when:
        WordReadback result = path.render('- one\n\n  two')

        then:
        verifyAll {
            result.bodyTexts() == ['one', 'two']
            result.body[0].numbering != null
            result.body[1].numbering == null
            result.body[1].indentLeft == MarkdownNumbering.INDENT_STEP_TWIPS
        }

        where:
        path << RenderPath.values().toList()
    }
}
