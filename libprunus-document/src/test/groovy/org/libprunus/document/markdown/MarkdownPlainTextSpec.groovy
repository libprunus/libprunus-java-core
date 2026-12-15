package org.libprunus.document.markdown

import static org.libprunus.document.text.output.ReportText.*

import java.nio.charset.StandardCharsets
import java.util.function.Consumer
import org.libprunus.document.markdown.fixture.SectionLedger
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.RenderKind
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.text.output.*
import spock.lang.Specification

class MarkdownPlainTextSpec extends Specification {
    private enum NodeKind {
        PARAGRAPH,
        HEADING,
        QUOTE,
        EMPHASIS,
        BOLD,
        SINGLE_STRIKETHROUGH,
        DOUBLE_STRIKETHROUGH,
        LITERAL,
        INLINE_CODE,
        FENCED_CODE,
        INDENTED_CODE,
        HTML_BLOCK,
        HTML_INLINE,
        SOFT_CJK_PAIR,
        SOFT_LATIN_THEN_CJK,
        SOFT_CJK_THEN_LATIN,
        SOFT_LATIN_PAIR,
        SOFT_TRIGRAM_THEN_CJK,
        SOFT_CJK_ACROSS_BOLD,
        SOFT_AFTER_LEADING_IMAGE,
        SOFT_BEFORE_TRAILING_IMAGE,
        HARD_BREAK,
        UNORDERED_LIST,
        ORDERED_LIST,
        TASK_UNCHECKED_EMPTY,
        TASK_CHECKED_EMPTY,
        TASK_UNCHECKED_BODY,
        TASK_CHECKED_BODY,
        TABLE,
        TABLE_UNEVEN_ROWS,
        TABLE_EMPTY_SINGLE_COLUMN,
        INLINE_LINK,
        REFERENCE_LINK,
        EXTENDED_AUTOLINK,
        IMAGE,
        THEMATIC_BREAK,
        LINK_DEFINITION,
        REFERENCED_FOOTNOTES,
        MULTIPARAGRAPH_FOOTNOTE,
        EMPTY_FOOTNOTE,
        UNREFERENCED_FOOTNOTE,
        MISSING_FOOTNOTE
    }

    private static MarkdownTree parseTree(String source) {
        MarkdownBudget budget = MarkdownBudget.create(MarkdownLimits.builder().build(), { false })
        (MarkdownParsing.parse(source, budget) as MarkdownParse.Parsed).tree()
    }

    def 'plain report fields export an approved destination once and extraction emits only its label'() {
        given:
        def address = 'https://example.org/'
        def source = "[${label}](${address})".toString()
        def extracted = new StringBuilder()

        when:
        MarkdownPlainText.append(parseTree(source), extracted::append)
        def filled = renderPlainFields(source)

        then:
        extracted.toString() == label
        filled == new TextFill.Filled("Body\n\nSite: \n\n${exported}".toString())

        where:
        label                  || exported
        'Docs'                 || 'Docs (https://example.org/)'
        'https://example.org/' || 'https://example.org/'
    }

    def 'preserves a leading signature character when Markdown has already been decoded'() {
        given:
        def initialBudget = MarkdownBudget.create(MarkdownLimits.builder().build(), { false })
        def decodedText = new StringBuilder()
        def rawText = new StringBuilder()
        String source = '\uFEFF# Heading'

        when:
        def decoded = MarkdownParsing.parseDecoded(source, initialBudget) as MarkdownParse.Parsed
        MarkdownPlainText.append(decoded.tree(), decodedText::append)
        MarkdownPlainText.append(parseTree(source), rawText::append)

        then:
        decodedText.toString() == source
        rawText.toString() == 'Heading'
    }

    def 'export preserves visible link labels and appends only an approved distinct destination'() {
        given:
        def output = new StringBuilder()

        when:
        MarkdownPlainText.appendForExport(parseTree(source), output::append)

        then:
        output.toString() == expected

        where:
        source                                    || expected
        '[](/catalog)'                            || '/catalog'
        '[catalog\nentry](/catalog)'              || 'catalog entry (/catalog)'
        '[catalog\n![cover](/cover)](/catalog)'   || 'catalog (/catalog)'
        '[catalog\nentry](javascript:blocked)'   || 'catalog entry'
        '[**/catalog**](/catalog)'               || '/catalog'
        '[label](/catalog) ![label](/cover)'      || 'label (/catalog) '
    }

    def 'joins only emitting blocks and preserves empty table columns as tabs'() {
        given:
        String source =
                '\n\n#\n\n甲\n\n>\n\n---\n\n乙\n\n' +
                '> outer\n>\n> > inner\n> >\n> > after\n>\n> tail\n\n' +
                '- first  \n  line\n- second\n\n' +
                '| A |  | B |\n| - | - | - |\n| A |  | B |\n| A | B |  |\n\n'
        String expected =
                '甲\n\n乙\n\nouter\n\ninner\n\nafter\n\ntail\n\n' +
                'first\nline\nsecond\n\nA\t\tB\nA\t\tB\nA\tB\t'
        MarkdownTree tree = parseTree(source)
        StringBuilder output = new StringBuilder()
        List<String> fragmentValues = []
        Consumer<String> collector = { String fragment ->
            fragmentValues.add(fragment)
            output.append(fragment)
        } as Consumer<String>

        when:
        MarkdownPlainText.append(tree, collector)

        then:
        String joined = output.toString()
        verifyAll {
            joined == expected
            Arrays.equals(joined.getBytes(StandardCharsets.UTF_8),
                    expected.getBytes(StandardCharsets.UTF_8))
            !joined.startsWith('\n')
            !joined.endsWith('\n')
            !fragmentValues.isEmpty()
            fragmentValues.every { !it.isEmpty() }
        }
    }

    def 'emits the prescribed plain characters for every supported Markdown node #nodeKind'() {
        given:
        MarkdownTree tree = parseTree(source)
        StringBuilder output = new StringBuilder()
        List<String> fragmentValues = []
        Consumer<String> collector = { String fragment ->
            fragmentValues.add(fragment)
            output.append(fragment)
        } as Consumer<String>

        when:
        MarkdownPlainText.append(tree, collector)

        then:
        String joined = output.toString()
        verifyAll {
            joined == expected
            Arrays.equals(joined.getBytes(StandardCharsets.UTF_8),
                    expected.getBytes(StandardCharsets.UTF_8))
            fragmentValues.every { !it.isEmpty() }
        }

        where:
        nodeKind                         | source                                                                                                           || expected
        NodeKind.PARAGRAPH               | 'Plain text'                                                                                                     || 'Plain text'
        NodeKind.HEADING                 | '## Heading'                                                                                                     || 'Heading'
        NodeKind.QUOTE                   | '> Quoted text'                                                                                                  || 'Quoted text'
        NodeKind.EMPHASIS                | '*emphasized*'                                                                                                   || 'emphasized'
        NodeKind.BOLD                    | '**strong**'                                                                                                     || 'strong'
        NodeKind.SINGLE_STRIKETHROUGH    | '~removed~'                                                                                                      || 'removed'
        NodeKind.DOUBLE_STRIKETHROUGH    | '~~removed~~'                                                                                                    || 'removed'
        NodeKind.LITERAL                 | 'A &amp; B'                                                                                                      || 'A & B'
        NodeKind.INLINE_CODE             | 'A `code` B'                                                                                                     || 'A code B'
        NodeKind.FENCED_CODE             | '~~~java\nA\nB\n~~~'                                                                                             || 'A\nB\n'
        NodeKind.INDENTED_CODE           | '    A\n    B'                                                                                                   || 'A\nB\n'
        NodeKind.HTML_BLOCK              | '<div>  \n甲  \n</div>  '                                                                                        || ''
        NodeKind.HTML_INLINE             | 'A <span>hi</span> B'                                                                                             || 'A hi B'
        NodeKind.SOFT_CJK_PAIR          | '甲\n乙'                                                                                                         || '甲 乙'
        NodeKind.SOFT_LATIN_THEN_CJK        | 'A\n乙'                                                                                                          || 'A 乙'
        NodeKind.SOFT_CJK_THEN_LATIN        | '甲\nB'                                                                                                          || '甲 B'
        NodeKind.SOFT_LATIN_PAIR      | 'A\nB'                                                                                                           || 'A B'
        NodeKind.SOFT_TRIGRAM_THEN_CJK    | '☰\n乙'                                                                                                          || '☰ 乙'
        NodeKind.SOFT_CJK_ACROSS_BOLD      | '**甲**\n乙'                                                                                                     || '甲 乙'
        NodeKind.SOFT_AFTER_LEADING_IMAGE | '![i](x)\n乙'                                                                                                   || '乙'
        NodeKind.SOFT_BEFORE_TRAILING_IMAGE | '甲\n![i](x)'                                                                                                  || '甲'
        NodeKind.HARD_BREAK              | 'A  \nB'                                                                                                         || 'A\nB'
        NodeKind.UNORDERED_LIST          | '- first\n- second'                                                                                              || 'first\nsecond'
        NodeKind.ORDERED_LIST            | '3. first\n4. second'                                                                                            || 'first\nsecond'
        NodeKind.TASK_UNCHECKED_EMPTY    | '- [ ] ![ignored](image.png)'                                                                                     || '☐'
        NodeKind.TASK_CHECKED_EMPTY      | '- [x] ![ignored](image.png)'                                                                                     || '☒'
        NodeKind.TASK_UNCHECKED_BODY     | '- [ ] do it'                                                                                                    || '☐ do it'
        NodeKind.TASK_CHECKED_BODY       | '- [x] done'                                                                                                     || '☒ done'
        NodeKind.TABLE                   | '| A | B | C |\n| - | - | - |\n| A |   | B |\n| A | B |   |'                                                        || 'A\tB\tC\nA\t\tB\nA\tB\t'
        NodeKind.TABLE_UNEVEN_ROWS       | '| A | B | C |\n| - | - | - |\n| short |\n| one | two | three | ignored |'                                       || 'A\tB\tC\nshort\t\t\none\ttwo\tthree'
        NodeKind.TABLE_EMPTY_SINGLE_COLUMN | '| A |\n| - |\n|   |\n| B |'                                                                                     || 'A\n\nB'
        NodeKind.INLINE_LINK             | '[label](https://example.invalid)'                                                                               || 'label'
        NodeKind.REFERENCE_LINK          | '[label][target]\n\n[target]: https://example.invalid'                                                           || 'label'
        NodeKind.EXTENDED_AUTOLINK        | 'see www.example.org now'                                                                                        || 'see www.example.org now'
        NodeKind.IMAGE                   | '甲![图](image.png)乙'                                                                                            || '甲乙'
        NodeKind.THEMATIC_BREAK          | '---'                                                                                                            || ''
        NodeKind.LINK_DEFINITION         | '[label]: https://example.invalid'                                                                               || ''
        NodeKind.REFERENCED_FOOTNOTES    | 'Before[^b] and[^a] again[^b].\n\n[^a]: Alpha with [^b] literal.\n[^b]: Beta.\n[^unused]: Hidden.'              || 'Before[^1] and[^2] again[^1].\n\n[^1] Beta.\n\n[^2] Alpha with [^b] literal.'
        NodeKind.MULTIPARAGRAPH_FOOTNOTE | 'Note[^a].\n\n[^a]: First paragraph.\n\n    Second paragraph.'                                             || 'Note[^1].\n\n[^1] First paragraph.\n\nSecond paragraph.'
        NodeKind.EMPTY_FOOTNOTE          | 'Note[^e].\n\n[^e]:'                                                                                            || 'Note[^1].\n\n[^1]'
        NodeKind.UNREFERENCED_FOOTNOTE   | '[^unused]: Hidden.'                                                                                             || ''
        NodeKind.MISSING_FOOTNOTE        | 'A[^missing]'                                                                                                    || 'A[^missing]'
    }

    def 'tree walking and saved-plan replay emit the same visible text for #scenario'() {
        given:
        MarkdownTree tree = parseTree(source)
        def planned = MarkdownSource.planBlocks([new MarkdownSource.BlockInput.Parsed(tree)], new SectionLedger())
        assert planned instanceof MarkdownSource.Result.Ready
        StringBuilder walked = new StringBuilder()
        StringBuilder replayed = new StringBuilder()

        when:
        MarkdownPlainText.append(tree, walked::append)
        MarkdownPlainText.append(planned.plan(), replayed::append)

        then:
        verifyAll {
            walked.toString() == expected
            replayed.toString() == expected
        }

        where:
        scenario                           | source                                                          || expected
        'nested quotes and lists'          | '> outer\n>\n> > inner\n\n- one\n- two'                         || 'outer\n\ninner\n\none\ntwo'
        'empty trailing cells'             | '| A | B | C |\n| - | - | - |\n| 1 |  |  |'                   || 'A\tB\tC\n1\t\t'
        'a row with extra columns'         | '| A | B |\n| - | - |\n| 1 | 2 | 3 |'                          || 'A\tB\n1\t2'
        'a row short of columns'           | '| A | B |\n| - | - |\n| 1 |'                                  || 'A\tB\n1\t'
        'footnotes'                        | 'Fact[^n] here.\n\n[^n]: Note.'                                || 'Fact[^1] here.\n\n[^1] Note.'
        'skipped HTML'                     | 'a <b>x</b>\n\n<div>q</div>\n\nz'                               || 'a x\n\nz'
        'task markers'                     | '- [x] checked\n- [ ] ![ignored](example.png)\n- ordinary'       || '☒ checked\n☐\nordinary'
        'hard and soft breaks'             | 'First <span>inside</span>\nsecond  \nthird'                     || 'First inside second\nthird'
    }
}
