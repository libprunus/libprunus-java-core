package org.libprunus.document.markdown

import static org.libprunus.document.markdown.MarkdownInsertions.Position.*
import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.*

import org.commonmark.node.Heading
import org.commonmark.node.Text
import org.libprunus.document.markdown.MarkdownInsertions.Result.Located
import org.libprunus.document.markdown.MarkdownInsertions.Result.Misplaced
import org.libprunus.document.markdown.MarkdownSource.Insertion
import org.libprunus.document.markdown.MarkdownSource.Result.Ready
import org.libprunus.document.markdown.fixture.SectionLedger
import org.libprunus.document.markdown.fixture.VisitCountingHeading
import spock.lang.Specification

class MarkdownInsertionsSpec extends Specification {
    private static final int SINGLE_TRAVERSAL_HEADING_VISIT_LIMIT = 32
    private static final String TABLE = '| slot | cell |\n| ---- | ---- |\n| slot | cell |'
    private static final String FENCE = '```lang\nslot\n```'

    def 'locates a uniquely addressable text slot in its original context'() {
        given:
        MarkdownTree template = parse(source)
        def candidate = slot(2, start, end)

        when:
        def result = MarkdownInsertions.locate(template, [candidate])

        then:
        result instanceof Located
        summary(result) == [[2, start, end, position]]

        where:
        source         | start | end || position
        'slot slot'    | 5     | 9   || INLINE
        'slot stays'   | 0     | 4   || INLINE
        'slot'         | 0     | 4   || BLOCK
        '# slot'       | 2     | 6   || INLINE
        '[slot](/ref)' | 1     | 5   || LINK_LABEL
        TABLE          | 34    | 38  || TABLE_CELL
        'a `slot`'     | 3     | 7   || INLINE_CODE
        FENCE          | 8     | 12  || CODE_BLOCK
    }

    def 'refuses a slot over syntax or autolink text'() {
        given:
        MarkdownTree template = parse(source)
        def candidate = slot(2, start, end)

        when:
        def result = MarkdownInsertions.locate(template, [candidate])

        then:
        result == new Misplaced(2)

        where:
        source                                          | start | end
        '[slot](/ref)'                                  | 7     | 11
        FENCE                                          | 3     | 7
        TABLE                                          | 18    | 22
        '| a | b |\n| - | - |'                         | 4     | 5
        'a *slot*'                                      | 1     | 5
        '<https://example.invalid>'                    | 1     | 24
        '| <https://example.invalid> | b |\n| - | - |' | 3     | 26
    }

    def 'locates original slot ranges inside quote list and code blocks after a BOM'() {
        given:
        String source = '> 𠮷 slot\r\n\r\n- slot + `slot`\r\n\r\n```slot\r\nslot\r\n```'
        MarkdownTree template = parse("\uFEFF${source}")
        def slots = [slot(0, 5, 9), slot(1, 15, 19), slot(2, 23, 27), slot(3, 41, 45)]

        when:
        def result = MarkdownInsertions.locate(template, slots)

        then:
        verifyAll {
            template.source() == source
            result instanceof Located
            summary(result) == [
                [0, 5, 9, INLINE], [1, 15, 19, INLINE], [2, 23, 27, INLINE_CODE], [3, 41, 45, CODE_BLOCK]
            ]
            result.positions().every { it.template().is(template) }
        }
    }

    def 'refuses a slot over a list separator or fence information after a BOM'() {
        given:
        String source = '> 𠮷 slot\r\n\r\n- slot + `slot`\r\n\r\n```slot\r\nslot\r\n```'
        MarkdownTree template = parse("\uFEFF${source}")
        def slots = [slot(0, 5, 9), slot(1, listStart, listEnd), slot(2, 23, 27), slot(3, fenceStart, fenceEnd)]

        when:
        def result = MarkdownInsertions.locate(template, slots)

        then:
        result == new Misplaced(misplaced)

        where:
        listStart | listEnd | fenceStart | fenceEnd || misplaced
        13        | 14      | 41         | 45       || 1
        15        | 19      | 35         | 39       || 3
    }

    def 'locates a link label between adjacent literal slots'() {
        given:
        MarkdownTree template = parse('slot [slot](/slot "slot") slot')
        def slots = [slot(0, 0, 4), slot(1, 6, 10), slot(2, 26, 30)]

        when:
        def result = MarkdownInsertions.locate(template, slots)

        then:
        result instanceof Located
        summary(result) == [[0, 0, 4, INLINE], [1, 6, 10, LINK_LABEL], [2, 26, 30, INLINE]]
    }

    def 'refuses a link destination or title between adjacent literal slots'() {
        given:
        MarkdownTree template = parse('slot [slot](/slot "slot") slot')
        def slots = [slot(0, 0, 4), slot(1, start, end), slot(2, 26, 30)]

        when:
        def result = MarkdownInsertions.locate(template, slots)

        then:
        result == new Misplaced(1)

        where:
        start | end
        13    | 17
        19    | 23
    }

    def 'locates ascending UTF-16 ranges at code point boundaries including touching ranges'() {
        given:
        MarkdownTree template = parse('𠮷 left *right* tail')
        def ranges = [[0, 0, 2], [3, 3, 5], [5, 5, 7]]
        def slots = ranges.collect { ordinal, start, end -> slot(ordinal, start, end) }

        when:
        def result = MarkdownInsertions.locate(template, slots)

        then:
        result instanceof Located
        summary(result) == ranges.collect { ordinal, start, end -> [ordinal, start, end, INLINE] }
    }

    def 'refuses the first invalid UTF-16 range or ordinal'() {
        given:
        MarkdownTree template = parse('𠮷 left *right* tail')
        def slots = ranges.collect { ordinal, start, end -> slot(ordinal, start, end) }

        when:
        def result = MarkdownInsertions.locate(template, slots)

        then:
        result == new Misplaced(misplaced)

        where:
        ranges                              || misplaced
        [[0, -1, 2], [3, 3, 5]]             || 0
        [[0, 1, 2], [3, 3, 5]]              || 0
        [[0, 0, 1], [3, 3, 5]]              || 0
        [[-1, 0, 2]]                       || -1
        [[0, 0, 2], [3, 6, 3]]              || 3
        [[0, 0, 2], [3, 5, 5]]              || 3
        [[0, 0, 2], [3, 16, 21]]            || 3
        [[0, 0, 2], [3, 3, 10]]             || 3
        [[0, 3, 6], [3, 5, 7], [5, 16, 21]] || 3
        [[0, 3, 6], [3, 3, 6]]              || 3
        [[0, 3, 6], [3, 0, 2]]              || 3
        [[5, 0, 2], [3, 3, 5]]              || 3
        [[3, 0, 2], [3, 3, 5]]              || 3
    }

    def 'locates a proven literal range after an escape for replacement'() {
        given:
        def template = parse(source)

        when:
        def result = MarkdownInsertions.locate(template, [slot(4, start, end)])

        then:
        result instanceof Located
        def at = result.positions().getFirst()
        def planned = MarkdownSource.plan(template, [new Insertion.Text(at, 'value')], new SectionLedger())
        planned instanceof Ready
        descendants(parse(fragments(planned).join()).root()).findAll { it instanceof Text }*.literal == expected

        where:
        source                                  | start | end || expected
        'a &amp; slot z'                         | 8     | 12  || ['a & value z']
        'a \\* slot z'                         | 5     | 9   || ['a * value z']
        '| name |\n| ---- |\n| a\\| slot |'   | 24    | 28  || ['name', 'a| value']
    }

    def 'locates #entity as one decoded character within a text literal'() {
        given:
        String source = "a${entity}z"
        def template = parse(source)
        def candidate = slot(4, 1, 1 + entity.length())

        when:
        def result = MarkdownInsertions.locate(template, [candidate])

        then:
        result instanceof Located
        def at = result.positions().getFirst()
        def text = MarkdownInsertions.node(at)
        def range = MarkdownInsertions.range(at)
        verifyAll {
            summary(result) == [[4, 1, source.length() - 1, INLINE]]
            text instanceof Text
            text.literal == 'a' + decoded + 'z'
            [range.start(), range.endExclusive()] == [1, 2]
        }

        where:
        entity  || decoded
        '&#32;' || ' '
        '&#10;' || '\n'
    }

    def 'refuses a slot range that splits decoded text'() {
        given:
        def template = parse(source)

        when:
        def result = MarkdownInsertions.locate(template, [slot(4, start, end)])

        then:
        result == new Misplaced(4)

        where:
        source                                  | start | end
        'a &amp; slot z'                         | 3     | 6
        'a \\* slot z'                         | 3     | 4
        '| name |\n| ---- |\n| a\\| slot |'   | 22    | 23
    }

    def 'locates a batch of slots within one template traversal'() {
        given:
        String marker = 'slot'
        String line = "# ${marker}\n"
        def template = parse(line * SINGLE_TRAVERSAL_HEADING_VISIT_LIMIT)
        List<VisitCountingHeading> headings = children(template.root()).collect {
            new VisitCountingHeading(it as Heading)
        }
        def slots = headings.indices.collect { ordinal ->
            int start = ordinal * line.length() + line.indexOf(marker)
            slot(ordinal, start, start + marker.length())
        }

        when:
        locations(template, slots)
        int batchVisits = headings.sum(0) { it.visits() }

        then:
        batchVisits == SINGLE_TRAVERSAL_HEADING_VISIT_LIMIT
    }

    def 'builds a slot snapshot without normalizing its coordinates'() {
        given:
        def builder = MarkdownInsertions.Slot.builder().ordinal(4).start(9).endExclusive(3)

        when:
        def first = builder.build()
        def second = builder.ordinal(5).start(2).endExclusive(6).build()

        then:
        verifyAll {
            [first.@ordinal, first.@start, first.@endExclusive] == [4, 9, 3]
            [second.@ordinal, second.@start, second.@endExclusive] == [5, 2, 6]
        }
    }

    def 'freezes the positions supplied to a successful location result'() {
        given:
        List<MarkdownInsertions.At> positions = []

        when:
        def result = new Located(positions)
        positions.add(null)

        then:
        result.positions().isEmpty()
    }

    private static List<List> summary(Located result) {
        result.positions().collect { [it.ordinal(), it.start(), it.endExclusive(), it.position()] }
    }
}
