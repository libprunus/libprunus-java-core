package org.libprunus.document.markdown

import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.*

import org.commonmark.ext.footnotes.FootnoteDefinition
import org.commonmark.ext.footnotes.FootnoteReference
import org.commonmark.node.BulletList
import org.commonmark.node.Text
import org.libprunus.document.markdown.MarkdownInsertions.Position
import org.libprunus.document.markdown.MarkdownSource.BlockInput
import org.libprunus.document.markdown.MarkdownSource.Insertion
import org.libprunus.document.markdown.MarkdownSource.Result.Misplaced
import org.libprunus.document.markdown.MarkdownSource.Result.Ready
import org.libprunus.document.markdown.MarkdownSource.Result.TemplateMisplaced
import org.libprunus.document.markdown.fixture.SectionLedger
import org.spockframework.runtime.model.parallel.Resources
import spock.lang.ResourceLock
import spock.lang.Specification

class MarkdownSourceSpec extends Specification {
    private static final String ALLOWED_TARGET = 'https://example.invalid/path?x=1&y=2'
    private static final String IMAGE_TARGET = 'https://example.invalid/asset.png'
    private static final String BLOCKED_VALUE = '[label](javascript:blocked)'
    private static final String LINK_VALUE = '[label](https://example.invalid/path)'

    private enum RangeCase {
        FOREIGN,
        OVERLAPPING,
        DESCENDING_ORDINALS
    }

    private enum InsertedValueKind {
        TEXT,
        MARKDOWN
    }

    def 'plans ordered inline label and block insertions and preserves their reread structure'() {
        given:
        def template = parse('one slot and [slot](/ref)\n\nslot')
        def insertions = orderedInsertions(template, false, labelValue)

        when:
        def result = MarkdownSource.plan(template, insertions, new SectionLedger())

        then:
        result instanceof Ready
        shapeOf(fragments(result).join()) == expected

        where:
        labelValue    || expected
        '*label*'     || ['Paragraph', 'one value and ', 'Link:/ref', 'Emphasis', 'label', 'Heading', 'Heading']
        BLOCKED_VALUE || ['Paragraph', 'one value and ', 'Link:/ref', 'label', 'Heading', 'Heading']
    }

    def 'refuses the first unrepresentable insertion before admitting later records'() {
        given:
        def template = parse('one slot and [slot](/ref)\n\nslot')
        def insertions = orderedInsertions(template, firstBlock, LINK_VALUE)
        def ledger = new SectionLedger()

        when:
        def result = MarkdownSource.plan(template, insertions, ledger)

        then:
        verifyAll {
            result == new Misplaced(ordinal, 0)
            ledger.admitted*.first() == [1L] * admittedUnits
        }

        where:
        firstBlock || ordinal | admittedUnits
        true       || 0       | 1
        false      || 1       | 4
    }

    def 'replaces only the located range when identical text shares one Markdown node'() {
        given:
        def template = parse('slot slot')
        def original = children(template.root().firstChild)
        assert original*.class == [Text]
        assert original[0].literal == 'slot slot'
        def at = locations(template, [slot(0, start, end)]).getFirst()
        assert [at.ordinal(), at.start(), at.endExclusive(), at.position()] == [0, start, end, Position.INLINE]

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Text(at, 'value')], new SectionLedger())

        then:
        result instanceof Ready
        fragments(result).join() == expected

        where:
        start | end || expected
        0     | 4   || 'value slot'
        5     | 9   || 'slot value'
    }

    def 'plans ascending local insertion ranges and ordinals in the same text node'() {
        given:
        def template = parse('slot slot tail')
        def first = locations(template, [slot(0, 0, 4)]).getFirst()
        def second = locations(template, [slot(1, 5, 9)]).getFirst()

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Text(first, 'one'),
            new Insertion.Text(second, 'two')], new SectionLedger())

        then:
        result instanceof Ready
        fragments(result).join() == 'one two tail'
    }

    def 'refuses the first foreign overlapping or descending insertion before admitting later records'() {
        given:
        String source = 'slot slot tail'
        def template = parse(source)
        def separate = parse(source)
        def first = locations(template, [slot(firstOrdinal, 0, 4)]).getFirst()
        def second = switch (rangeCase) {
            case RangeCase.FOREIGN -> locations(separate, [slot(1, 5, 9)]).getFirst()
            case RangeCase.OVERLAPPING -> locations(template, [slot(1, 2, 7)]).getFirst()
            case RangeCase.DESCENDING_ORDINALS -> locations(template, [slot(2, 5, 9)]).getFirst()
        }
        def laterForeign = locations(separate, [slot(laterOrdinal, 10, 14)]).getFirst()
        def insertions = [new Insertion.Text(first, 'one'), new Insertion.Text(second, 'two'),
            new Insertion.Text(laterForeign, 'end')]
        def ledger = new SectionLedger()

        when:
        def result = MarkdownSource.plan(template, insertions, ledger)

        then:
        verifyAll {
            result == new Misplaced(ordinal, 0)
            ledger.admitted*.first() == [1L] * admittedUnits
        }

        where:
        rangeCase                     | firstOrdinal | laterOrdinal || ordinal | admittedUnits
        RangeCase.FOREIGN             | 0            | 2            || 1       | 3
        RangeCase.OVERLAPPING         | 0            | 2            || 1       | 2
        RangeCase.DESCENDING_ORDINALS | 3            | 4            || 2       | 2
    }

    def 'writes source that rereads with the same structure and literal HTML whitespace'() {
        given:
        def template = parse('slot')
        def at = locations(template, [slot(0, 0, 4)]).getFirst()
        def insertion = literal ? new Insertion.Text(at, source) : new Insertion.Markdown(at, parse(source))

        when:
        def result = MarkdownSource.plan(template, [insertion], new SectionLedger())

        then:
        result instanceof Ready
        shapeOf(fragments(result).join()) == expected

        where:
        sample       | literal | source                                               || expected
        'text'       | true    | '- memo\n# title'                                    || ['Paragraph', '- memo', 'HardLineBreak', '# title']
        'code'       | false   | '`one`'                                              || ['Paragraph', 'Code:one']
        'links'      | false   | "[open](${ALLOWED_TARGET}) [blocked](javascript:blocked)" || ['Paragraph', 'Link:' + ALLOWED_TARGET, 'open', ' blocked']
        'uppercase HTTP' | false | '[x](HTTP://example.com)'                            || ['Paragraph', 'Link:HTTP://example.com', 'x']
        'block HTML' | false   | '<div>  \nrow   \n</div>'                            || ['Paragraph', '<div>  \nrow   \n</div>']
        'inline HTML'| false   | 'before <span> after'                               || ['Paragraph', 'before <span> after']
        'image'      | false   | "before ![caption](${IMAGE_TARGET}) after"         || ['Paragraph', 'before ', 'Image:' + IMAGE_TARGET, 'caption', ' after']
        'blocked link with ordinary label'   | false | '[plain label](javascript:blocked)'         || ['Paragraph', 'plain label']
        'footnote'   | false   | 'note[^first]\n\n[^first]: Detail.'                 || ['Paragraph', 'note', 'FootnoteReference:0', 'FootnoteDefinition', 'Paragraph', 'Detail.']
        'table'      | false   | '| value | count |\n| --- | --- |\n| a\\|b | 1 |'  ||
                ['TableBlock', 'TableHead', 'TableRow', 'TableCell', 'value', 'TableCell', 'count',
                 'TableBody', 'TableRow', 'TableCell', 'a|b', 'TableCell', '1']
    }

    @ResourceLock(Resources.LOCALE)
    def 'preserves an uppercase IRCS scheme under the Turkish default locale'() {
        given:
        Locale previous = Locale.getDefault()
        Locale previousDisplay = Locale.getDefault(Locale.Category.DISPLAY)
        Locale previousFormat = Locale.getDefault(Locale.Category.FORMAT)
        Locale.setDefault(Locale.forLanguageTag('tr'))
        def template = parse('[x](IRCS://example.com)')

        when:
        def result = MarkdownSource.plan(template, [], new SectionLedger())

        then:
        result instanceof Ready
        shapeOf(fragments(result).join()) == ['Paragraph', 'Link:IRCS://example.com', 'x']

        cleanup:
        Locale.setDefault(previous)
        Locale.setDefault(Locale.Category.DISPLAY, previousDisplay)
        Locale.setDefault(Locale.Category.FORMAT, previousFormat)
    }

    def 'refuses an inserted blocked link whose label would become an autolink'() {
        given:
        def template = parse('slot')
        def at = locations(template, [slot(0, 0, 4)]).getFirst()
        def value = parse('[www.example.invalid](javascript:blocked)')

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Markdown(at, value)], new SectionLedger())

        then:
        result == new Misplaced(0, 0)
    }

    def 'reports a blocked link whose label would become an autolink as a template placement refusal'() {
        given:
        def template = parse('[www.example.com](javascript:x)')

        when:
        def result = MarkdownSource.plan(template, [], new SectionLedger())

        then:
        result == new TemplateMisplaced()
    }

    def 'raw HTML that would expose an automatic link when written literally refuses at its own source'() {
        given:
        def html = '<div>\nwww.example.org\n</div>'
        def template = parse(inserted ? 'slot' : html)
        def insertions = inserted ? [new Insertion.Markdown(locations(template, [slot(2, 0, 4)]).first(), parse(html))] : []
        def ledger = new SectionLedger()

        when:
        def result = MarkdownSource.plan(template, insertions, ledger)

        then:
        verifyAll {
            result == (inserted ? new Misplaced(2, 0) : new TemplateMisplaced())
            ledger.admitted*.last().sum(0L) == 0L
        }

        where:
        inserted << [true, false]
    }

    def 'rereads a tight list item with a paragraph followed by a thematic break'() {
        given:
        String source = '- item\n  ***'
        def template = parse(source)

        when:
        def result = MarkdownSource.plan(template, [], new SectionLedger())

        then:
        result instanceof Ready
        String emitted = fragments(result).join()
        verifyAll {
            shapeOf(emitted) == ['BulletList', 'ListItem', 'Paragraph', 'item', 'ThematicBreak']
            def list = parse(emitted).root().firstChild
            list instanceof BulletList
            list.tight
        }
    }

    def 'source serialization preserves the parsed block boundaries and produces the same visible output'() {
        given:
        def template = parse(source)
        def visible = new StringBuilder()
        MarkdownPlainText.append(template, visible::append)

        when:
        def result = MarkdownSource.plan(template, [], new SectionLedger())

        then:
        result instanceof Ready
        def emitted = fragments(result).join()
        def reread = new StringBuilder()
        MarkdownPlainText.append(parse(emitted), reread::append)
        def before = shapeOf(source)
        def after = shapeOf(emitted)
        verifyAll {
            before.size() == after.size()
            !before.empty
            before == after
            visible.toString() == expected
            reread.toString() == expected
        }

        where:
        source                                               || expected
        '>\n\n> visible'                                   || 'visible'
        '> - [ ] one\n> - [x] two'                         || '☐ one\n☒ two'
        '3. item\n\n   second\n\n4. tail'                || 'item\n\nsecond\ntail'
        '-\n- second'                                      || 'second'
        '>     # quoted code\n>     - code item'           || '# quoted code\n- code item\n'
        '- text\n\n      code\n      row'                 || 'text\n\ncode\nrow\n'
    }

    def 'refuses a #breakKind in a #host from a #valueKind insertion at its ordinal'() {
        given:
        def template = parse(source)
        int start = source.indexOf('slot')
        def at = locations(template, [slot(3, start, start + 'slot'.length())]).getFirst()
        def insertion = valueKind == InsertedValueKind.TEXT ? new Insertion.Text(at, writtenText) :
                new Insertion.Markdown(at, parse(markdown))

        when:
        def result = MarkdownSource.plan(template, [insertion], new SectionLedger())

        then:
        result == new Misplaced(3, 0)

        where:
        [host, source, valueKind, breakKind, writtenText, markdown] << [
            [['table cell', '| slot | b |\n| --- | --- |'], ['heading', '# slot']],
            InsertedValueKind.values().toList(),
            [
                ['soft break', 'a\n b', 'a\n b'],
                ['hard break', 'a\\\nb', 'a\\\nb'],
                ['literal LF', 'a\nb', 'a&#10;b']
            ]
        ].combinations().collect { placement, kind, value -> placement + [kind] + value }
    }

    def 'writes a link label as plain text when the target contains #name'() {
        given:
        def template = parse('slot')
        def at = locations(template, [slot(0, 0, 4)]).getFirst()
        def value = parse("[label](<https://example.invalid/path&#${codePoint};suffix>)")
        assert value.root().firstChild.firstChild.destination.codePoints().toArray().contains(codePoint)

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Markdown(at, value)], new SectionLedger())

        then:
        result instanceof Ready
        shapeOf(fragments(result).join()) == ['Paragraph', 'label']

        where:
        name         | codePoint
        'C0 control' | 9
        'DEL'        | 127
    }

    def 'writes separate footnote definitions for each insertion and leaves references inside definitions literal'() {
        given:
        def template = parse('one slot then slot then slot')
        def positions = locations(template, [slot(0, 4, 8), slot(1, 14, 18), slot(2, 24, 28)])
        def repeated = parse('same[^note] same[^note]\n\n[^note]: First [^nested].\n\n[^nested]: Unused.')
        def other = parse('other[^note]\n\n[^note]: Second.')
        def insertions = [
            new Insertion.Markdown(positions[0], repeated),
            new Insertion.Markdown(positions[1], repeated),
            new Insertion.Markdown(positions[2], other)
        ]

        when:
        def result = MarkdownSource.plan(template, insertions, new SectionLedger())

        then:
        result instanceof Ready
        def nodes = descendants(parse(fragments(result).join()).root())
        def definitions = nodes.findAll { it instanceof FootnoteDefinition }
        def references = nodes.findAll { it instanceof FootnoteReference }
        verifyAll {
            definitions.collect { it.firstChild.firstChild.literal } == ['First [^nested].', 'First [^nested].', 'Second.']
            definitions*.label.toSet().size() == 3
            references.collect { reference ->
                definitions.findIndexOf { it.label == reference.label }
            } == [0, 0, 1, 1, 2]
        }
    }

    def 'refuses literal autolinks and line breaks that the inline context cannot preserve'() {
        given:
        def template = parse(source)
        def at = locations(template, [slot(3, start, start + 4)]).getFirst()

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Text(at, value)], new SectionLedger())

        then:
        result == new Misplaced(3, 0)

        where:
        source                         | start | value
        'Read slot.'                   | 5     | '<https://example.invalid>'
        'Read slot.'                   | 5     | 'https://example.invalid'
        'Read slot.'                   | 5     | 'www.example.invalid'
        'Read slot.'                   | 5     | 'note@example.invalid'
        'Read wwwslot.example.'        | 8     | '.lane'
        'Read slot\n\n## Next'        | 5     | 'note\n'
        '| slot | b |\n| --- | --- |' | 2     | 'a\nb'
        'Read `slot`.'                 | 6     | 'a\nb'
    }

    def 'preserves literal text that fits a link label paragraph table cell or code context'() {
        given:
        def template = parse(source)
        def at = locations(template, [slot(3, start, start + 4)]).getFirst()

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Text(at, value)], new SectionLedger())

        then:
        result instanceof Ready
        shapeOf(fragments(result).join()) == expected

        where:
        source                         | start | value                 || expected
        'Read [slot](/ref)'             | 6     | 'www.example.invalid' || ['Paragraph', 'Read ', 'Link:/ref', 'www.example.invalid']
        'Read slotend'                  | 5     | 'note\n'              || ['Paragraph', 'Read note', 'HardLineBreak', 'end']
        '| slot | b |\n| --- | --- |'  | 2     | 'a|b'                 || ['TableBlock', 'TableHead', 'TableRow', 'TableCell', 'a|b', 'TableCell', 'b']
        'Read `slot`.'                  | 6     | '  a``b  '           || ['Paragraph', 'Read ', 'Code:  a``b  ', '.']
        '```\nslot\n```'             | 4     | 'a\n````\nb'        || ['FencedCodeBlock:a\n````\nb\n']
    }

    def 'plans literal and parsed blocks in input order without separators for empty blocks'() {
        given:
        List<BlockInput> blocks = allEmpty ? [new BlockInput.Literal(''), new BlockInput.Parsed(parse(''))] : [
            new BlockInput.Literal('## Text'), new BlockInput.Literal(''),
            new BlockInput.Parsed(parse('## Text')), new BlockInput.Parsed(parse(''))
        ]

        when:
        def result = MarkdownSource.planBlocks(blocks, new SectionLedger())

        then:
        result instanceof Ready
        String source = fragments(result).join()
        verifyAll {
            shapeOf(source) == expected
            source.count('\n\n') == separators
            !source.startsWith('\n')
            !source.endsWith('\n\n')
            (source == '') == allEmpty
        }

        where:
        allEmpty || expected                                         | separators
        false    || ['Paragraph', '## Text', 'Heading', 'Text']        | 1
        true     || []                                               | 0
    }

    def 'writes the literal blocks in order across an empty block'() {
        given:
        List<BlockInput> blocks = ['prefix', '', 'first', 'second'].collect { new BlockInput.Literal(it) }

        when:
        def result = MarkdownSource.planBlocks(blocks, new SectionLedger())

        then:
        result instanceof Ready
        fragments(result).join() == 'prefix\n\nfirst\n\nsecond'
    }

    def 'refuses the first unrepresentable block at its original input index after an empty block'() {
        given:
        List<BlockInput> blocks = ['prefix', '', first, 'note@example.invalid'].collect { new BlockInput.Literal(it) }

        when:
        def result = MarkdownSource.planBlocks(blocks, new SectionLedger())

        then:
        result == new Misplaced(misplaced, offset)

        where:
        first                 || misplaced | offset
        'www.example.invalid'    || 2 | 0
        '😀 www.example.invalid' || 2 | 3
        'first'               || 3 | 0
    }

    def 'projects substituted text across invisible blocks and detached sections'() {
        given:
        def tree = parse('**slot**\n\n![alt](/image)')
        def at = locations(tree, [slot(0, 2, 6)]).first()
        def main = MarkdownSource.plan(tree, [new Insertion.Text(at, '*literal*')], new SectionLedger()).plan()
        def section = MarkdownSource.planBlocks([new BlockInput.Parsed(parse('---\n\n# End'))], new SectionLedger()).plan()
        def detached = MarkdownSource.detach(section, new SectionLedger()).section()
        def composed = MarkdownSource.compose(main, [new MarkdownSource.PlacedSection(1, detached)], new SectionLedger()).plan()
        def text = new StringBuilder()

        when:
        MarkdownPlainText.append(composed, text::append)

        then:
        text.toString() == '*literal*\n\nEnd'
    }

    private static List<Insertion> orderedInsertions(MarkdownTree template, boolean firstBlock, String labelValue) {
        def positions = locations(template, [slot(0, 4, 8), slot(1, 14, 18), slot(2, 27, 31)])
        [
            firstBlock ? new Insertion.Markdown(positions[0], parse('## Too large')) :
                    new Insertion.Text(positions[0], 'value'),
            new Insertion.Markdown(positions[1], parse(labelValue)),
            new Insertion.Markdown(positions[2], parse('## Heading'))
        ]
    }

    def 'table rows are written from the parser-normalized cells so short, long and explicitly empty rows agree'() {
        given:
        def planned = MarkdownSource.planBlocks([new BlockInput.Parsed(parse(source))], new SectionLedger())

        when:
        def text = fragments(planned).join()

        then:
        verifyAll {
            text == expected
            shapeOf(text) == shapeOf(source)
        }

        where:
        source                                                  || expected
        '| A | B |\n| - | - |\n| 1 | 2 | 3 |\n| 4 |'          || '| A | B |\n| --- | --- |\n| 1 | 2 |\n| 4 |  |'
        '| A | B |\n| - | - |\n| 1 |  |'                      || '| A | B |\n| --- | --- |\n| 1 |  |'
        '| A | B |\n| :- | -: |\n| 1 | 2 |'                    || '| A | B |\n| :--- | ---: |\n| 1 | 2 |'
    }
}
