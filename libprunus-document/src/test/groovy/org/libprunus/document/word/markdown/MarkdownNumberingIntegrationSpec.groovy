package org.libprunus.document.word.markdown

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.ConversionRun
import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.template.WordFill
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class MarkdownNumberingIntegrationSpec extends Specification {
    private static final int LIST_DEPTH = MarkdownLimits.LIST_DEPTH
    private static final WordLimits LOOSE_NESTING = WordLimitsBuilder.limits(maximumNesting: 100)

    private static List<Integer> generatedLevelCounts(byte[] docx) {
        new XWPFDocument(new ByteArrayInputStream(docx)).withCloseable { XWPFDocument document ->
            document.numbering.abstractNums.collect { it.CTAbstractNum.lvlList.size() }
        }
    }

    private static int listLevels(NestedShape shape, int depth) {
        switch (shape) {
            case NestedShape.BULLET_LISTS:
            case NestedShape.ORDERED_LISTS:
                return depth
            case NestedShape.QUOTES_AND_LISTS:
                return depth.intdiv(2)
            case NestedShape.LISTS_AND_QUOTES:
                return (depth + 1).intdiv(2)
            default:
                return 0
        }
    }

    def 'plain lists up to the shared list depth are numbered level by level and every numbering defines that many levels'() {
        when:
        WordReadback result = path.render(shape.markdown(depth), LOOSE_NESTING)

        then:
        verifyAll {
            result.body*.numbering*.level == (0..<depth)
            generatedLevelCounts(result.bytes).every { it == LIST_DEPTH }
            !generatedLevelCounts(result.bytes).isEmpty()
        }

        where:
        [path, shape, depth] << RenderPath.withEachPath(
                [NestedShape.BULLET_LISTS, NestedShape.ORDERED_LISTS].collectMany { shape ->
                    [LIST_DEPTH - 1, LIST_DEPTH].collect { depth -> [shape, depth] }
                })
    }

    def 'lists interleaved with quotes are admitted while at most the shared list depth of them are open'() {
        when:
        WordReadback result = path.render(shape.markdown(depth), LOOSE_NESTING)

        then:
        verifyAll {
            listLevels(shape, depth) == LIST_DEPTH
            result.bodyTexts().last() == 'item0'
            result.body.last().numbering != null
        }

        where:
        [path, shape, depth] << RenderPath.withEachPath([
            [NestedShape.QUOTES_AND_LISTS, 2 * LIST_DEPTH],
            [NestedShape.LISTS_AND_QUOTES, 2 * LIST_DEPTH - 1]
        ])
    }

    def 'one list level past the shared list depth is returned as too deep and no document is written on the markdown path'() {
        when:
        ConversionRun run = ConversionRun.of(shape.markdown(depth), LOOSE_NESTING)

        then:
        verifyAll {
            listLevels(shape, depth) == LIST_DEPTH + 1
            run.result == new WordConversion.Unconverted(WordValueRefusal.NESTING_TOO_DEEP)
            run.bytes.length == 0
        }

        where:
        shape                        | depth
        NestedShape.BULLET_LISTS     | LIST_DEPTH + 1
        NestedShape.ORDERED_LISTS    | LIST_DEPTH + 1
        NestedShape.QUOTES_AND_LISTS | 2 * LIST_DEPTH + 2
        NestedShape.LISTS_AND_QUOTES | 2 * LIST_DEPTH + 1
    }

    def 'one list level past the shared list depth is returned as too deep naming the field and nothing is written on the template path'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        TemplateValues values = TemplateValues.builder().markdown('note', shape.markdown(depth)).build()

        when:
        FillRun run = FillRun.of(template, values, LOOSE_NESTING)

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.NESTING_TOO_DEEP, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }

        where:
        shape                        | depth
        NestedShape.BULLET_LISTS     | LIST_DEPTH + 1
        NestedShape.ORDERED_LISTS    | LIST_DEPTH + 1
        NestedShape.QUOTES_AND_LISTS | 2 * LIST_DEPTH + 2
        NestedShape.LISTS_AND_QUOTES | 2 * LIST_DEPTH + 1
    }
}
