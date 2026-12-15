package org.libprunus.document.word.markdown

import ch.qos.logback.classic.Level
import org.libprunus.document.markdown.fixture.MarkdownBudgetCase
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.fixture.ValueKind
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.markdown.content.MarkdownNumbering
import org.libprunus.document.word.markdown.fixture.MarkdownShapes
import org.libprunus.document.word.template.WordFill
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.MarkerCompanion
import org.libprunus.document.word.template.fixture.PartValues
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.ResourceLock
import spock.lang.Specification

class WordTemplatesMarkdownValuesIntegrationSpec extends Specification {

    def 'an inline only value is rendered in the middle of a paragraph with its own formatting'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Label: {{note}}!').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', '*slanted* text').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['Label: slanted text!']
            result.propertyValuesOver(0, 'slanted', 'formatting') == ['italic']
            result.propertyValuesOver(0, 'Label: ', 'formatting') == ['plain']
            result.propertyValuesOver(0, ' text!', 'formatting') == ['plain']
        }
    }

    def 'an inline only value alone in its paragraph keeps the paragraph and its style'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraphStyle('MemoNote', 'Memo Note')
                .paragraph('Intro')
                .styledParagraph('MemoNote', '{{note}}')
                .paragraph('Outro')
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', '*slanted* text').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['Intro', 'slanted text', 'Outro']
            result.bodyStyleNames()[1] == 'Memo Note'
        }
    }

    def 'a block value in a paragraph that also holds anything but blank text and bookmarks is returned as not alone and nothing is written'() {
        when:
        FillRun run = FillRun.of(companion.besidePlaceholder(), TemplateValues.builder().markdown('note', '# Title').build())

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.BLOCKS_NOT_ALONE, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }

        where:
        companion << MarkerCompanion.beside()
    }

    def 'a block value in a paragraph that also holds only blank text, bookmarks, spelling marks and page break marks is rendered'() {
        when:
        FillRun run = FillRun.of(companion.besidePlaceholder(), TemplateValues.builder().markdown('note', '# Title').build())

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            WordReadback.of(run.bytes).bodyTexts() == ['Intro', 'Title']
        }

        where:
        companion << MarkerCompanion.harmless()
    }

    def 'an inline value beside a #companion is rendered and the companion is kept'() {
        when:
        FillRun run = FillRun.of(companion.besidePlaceholder(), TemplateValues.builder().markdown('note', '*slanted*').build())

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            WordReadback.of(run.bytes).body[1].runs.findAll { it.italic }*.text == ['slanted']
            OutputPackage.documentXml(run.bytes).contains(companion.xmlElement())
        }

        where:
        companion << MarkerCompanion.beside()
    }

    def 'a block value in the middle of a paragraph is returned as not alone and nothing is written'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Label: {{note}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', markdown).build())

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.BLOCKS_NOT_ALONE, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }

        where:
        markdown << [
            '# Title',
            'a\n\nb',
            '- a',
            '1. a',
            '> quote',
            '```\ncode\n```',
            '---',
            '| a |\n|---|\n| b |',
            '[a]: https://example.org/a',
            'See [a].\n\n[a]: https://example.org/a',
            'x[^1]\n\n[^1]: Note.',
            '[^1]: Unused note.'
        ]
    }

    def 'a block value that is the only content of its paragraph replaces that paragraph'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{note}}')
                .paragraph('Outro')
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', '# Title\n\nbody').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['Intro', 'Title', 'body', 'Outro']
            result.bodyStyleNames()[1] == 'heading 1'
        }
    }

    def 'the paragraphs of a block value take the style of the placeholder paragraph'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraphStyle('MemoNote', 'Memo Note')
                .styledParagraph('MemoNote', '{{note}}')
                .build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', 'one\n\ntwo').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['one', 'two']
            result.bodyStyleNames() == ['Memo Note', 'Memo Note']
        }
    }

    def 'a block value that is the only content of a table cell paragraph is rendered inside the cell'() {
        given:
        byte[] template = WordTemplateBuilder.template().table([['Label', '{{note}}']]).build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', 'a\n\nb').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.tableTexts() == [[['Label', 'a\nb']]]
            result.bodyTexts() == []
        }
    }

    def 'a block value inside a repeated part is rendered once per item'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{#group}}')
                .paragraph('{{note}}')
                .paragraph('{{/group}}')
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('group', [
                    TemplateValues.builder().markdown('note', '# One').build(),
                    TemplateValues.builder().markdown('note', '# Two').build()
                ])
                .build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.bodyTexts() == ['One', 'Two']
            result.bodyStyleNames() == ['heading 1', 'heading 1']
        }
    }

    def 'an inline markdown value in a header is rendered with its formatting'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('body').header('Head {{note}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', '*slanted*').build())

        then:
        WordReadback result = WordReadback.of(run.bytes)
        verifyAll {
            result.headers == [['Head slanted']]
            result.headerParagraphs[0][0].propertyValuesOver('slanted', 'formatting') == ['italic']
            result.headerParagraphs[0][0].propertyValuesOver('Head ', 'formatting') == ['plain']
        }
    }

    def 'a block value inside a repeated part that is not alone is named by item and field'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{#group}}')
                .paragraph('Label {{note}}')
                .paragraph('{{/group}}')
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('group', [
                    TemplateValues.builder().markdown('note', '*fine*').build(),
                    TemplateValues.builder().markdown('note', '# Title').build()
                ])
                .build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.BLOCKS_NOT_ALONE, ValuePosition.ROOT.member('group').index(1).member('note'))
            run.bytes.length == 0
        }
    }

    def 'nesting up to the limit is rendered'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumNesting: limit)

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', shape.markdown(depth)).build(), limits)

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            WordReadback.of(run.bytes).bodyTexts() == expectedTexts
        }

        where:
        shape                      | limit | depth || expectedTexts
        NestedShape.QUOTES          | 3     | 3     || ['item0']
        NestedShape.QUOTES          | 3     | 1     || ['item0']
        NestedShape.QUOTES          | 1     | 1     || ['item0']
        NestedShape.BULLET_LISTS    | 3     | 3     || MarkdownShapes.texts(3)
        NestedShape.BULLET_LISTS    | 1     | 1     || MarkdownShapes.texts(1)
        NestedShape.ORDERED_LISTS   | 3     | 3     || MarkdownShapes.texts(3)
        NestedShape.ORDERED_LISTS   | 1     | 1     || MarkdownShapes.texts(1)
        NestedShape.QUOTES_AND_LISTS | 2     | 2     || ['item0']
        NestedShape.QUOTES_AND_LISTS | 3     | 3     || ['item0']
        NestedShape.LISTS_AND_QUOTES | 2     | 2     || ['item0']
        NestedShape.LISTS_AND_QUOTES | 3     | 3     || ['', 'item0']
    }

    def 'nesting one level past the limit is returned as too deep naming the field and nothing is written'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        TemplateValues values = TemplateValues.builder().markdown('note', shape.markdown(limit + 1)).build()

        when:
        FillRun run = FillRun.of(template, values, WordLimitsBuilder.limits(maximumNesting: limit))

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.NESTING_TOO_DEEP, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }

        where:
        [shape, limit] << [NestedShape.values().toList(), [1, 3]].combinations()
    }

    @ResourceLock('org.libprunus.document')
    def 'an explicitly raised Markdown nesting limit renders the deeper quote without a refusal event'() {
        given:
        int depth = MarkdownLimits.NESTING + 1
        byte[] template = WordTemplateBuilder.template().paragraph('Before').paragraph('{{note}}').paragraph('After').build()
        TemplateValues values = TemplateValues.builder().markdown('note', MarkdownShapes.quotes(depth)).build()
        RefusalLog log = new RefusalLog()

        when:
        MarkdownLimits markdownLimits = MarkdownLimits.builder().maximumNesting(depth).build()
        WordLimits limits = WordLimitsBuilder.limits(maximumNesting: depth, markdownLimits: markdownLimits)
        FillRun run = FillRun.of(template, values, limits)

        then:
        WordReadback output = run.bytes.length == 0 ? null : run.readback()
        verifyAll {
            run.result instanceof WordFill.Filled
            output?.bodyTexts() == ['Before', 'item0', 'After']
            output?.body?.getAt(1)?.indentLeft == depth * MarkdownNumbering.INDENT_STEP_TWIPS
            log.events().empty
        }

        cleanup:
        log?.close()
    }

    @ResourceLock('org.libprunus.document')
    def 'template filling over its #policy nesting allowance logs one redacted refusal and writes no bytes'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{privateNote}}').build()
        TemplateValues values = TemplateValues.builder().markdown('privateNote', '> ' * depth + MarkdownBudgetCase.LINK).build()
        WordLimits limits = WordLimitsBuilder.limits(maximumNesting: wordLimit)
        RefusalLog log = new RefusalLog()
        def message = MarkdownBudgetCase.NESTING.parseMessage()

        when:
        FillRun run = FillRun.of(template, values, limits)

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.NESTING_TOO_DEEP, ValuePosition.ROOT.member('privateNote'))
            run.bytes.length == 0
            log.events() == [[MarkdownRefusal.name, Level.DEBUG, message, null]]
        }

        cleanup:
        log?.close()

        where:
        policy             | depth                      | wordLimit
        'Markdown default' | MarkdownLimits.NESTING + 1 | MarkdownLimits.NESTING + 1
        'Word limit'       | 9                          | 8
    }

    def 'a value of exactly the character limit is rendered whatever its kind'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        String atLimit = 'x' * 20

        when:
        FillRun run = FillRun.of(template, kind.add(TemplateValues.builder(), 'note', atLimit).build(), WordLimitsBuilder.limits(maximumValueCharacters: 20))

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            WordReadback.of(run.bytes).bodyTexts() == [atLimit]
        }

        where:
        kind << ValueKind.values().toList()
    }

    def 'a value one character over the character limit is returned as too long naming the field and nothing is written'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()

        when:
        FillRun run = FillRun.of(template, kind.add(TemplateValues.builder(), 'note', 'x' * 21).build(), WordLimitsBuilder.limits(maximumValueCharacters: 20))

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }

        where:
        kind << ValueKind.values().toList()
    }

    def 'a value too long inside a repeated part is named by item and field'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{#group}}')
                .paragraph('{{label}}')
                .paragraph('{{/group}}')
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('group', [PartValues.item('ok'), PartValues.item('x' * 21)])
                .build()

        when:
        FillRun run = FillRun.of(template, values, WordLimitsBuilder.limits(maximumValueCharacters: 20))

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, ValuePosition.ROOT.member('group').index(1).member('label'))
            run.bytes.length == 0
        }
    }

    def 'when several values exceed the limit the first in declaration order and then item order is named'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{first}}')
                .paragraph('{{#second}}')
                .paragraph('{{label}}')
                .paragraph('{{/second}}')
                .build()
        TemplateValues values = TemplateValues.builder()
                .text('first', firstValue)
                .part('second', [PartValues.item('ok'), PartValues.item(secondOne), PartValues.item(secondTwo)])
                .build()

        when:
        FillRun run = FillRun.of(template, values, WordLimitsBuilder.limits(maximumValueCharacters: 20))

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, expectedPosition)
            run.bytes.length == 0
        }

        where:
        firstValue | secondOne | secondTwo || expectedPosition
        'x' * 21   | 'x' * 22  | 'x' * 23  || ValuePosition.ROOT.member('first')
        'ok'       | 'x' * 21  | 'x' * 22  || ValuePosition.ROOT.member('second').index(1).member('label')
        'ok'       | 'ok'      | 'x' * 22  || ValuePosition.ROOT.member('second').index(2).member('label')
    }

    def 'a block value ending in a table placed in a header keeps a trailing paragraph'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('body').header('{{note}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', 'text\n\n| a |\n|---|\n| b |').build())

        then:
        WordReadback.of(run.bytes).headerOutlines == [['P:text', 'T', 'P:']]
    }
}
