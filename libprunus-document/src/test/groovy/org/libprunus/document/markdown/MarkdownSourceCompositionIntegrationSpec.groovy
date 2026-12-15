package org.libprunus.document.markdown

import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.*

import org.commonmark.ext.footnotes.FootnoteDefinition
import org.commonmark.ext.footnotes.FootnoteReference
import org.commonmark.node.BulletList
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.OrderedList
import org.libprunus.document.markdown.MarkdownSource.BlockInput
import org.libprunus.document.markdown.MarkdownSource.Composition
import org.libprunus.document.markdown.MarkdownSource.Detachment
import org.libprunus.document.markdown.MarkdownSource.PlacedSection
import org.libprunus.document.markdown.MarkdownSource.SectionBound
import org.libprunus.document.markdown.MarkdownSource.SectionCost
import org.libprunus.document.markdown.MarkdownSource.SectionCounter
import org.libprunus.document.markdown.fixture.SectionLedger
import spock.lang.Specification

class MarkdownSourceCompositionIntegrationSpec extends Specification {
    def 'transfers a literal with its UTF-16 cost and no new reservations'() {
        given:
        def input = new BlockInput.Literal('a😀')
        def original = MarkdownSource.planBlocks([input], new SectionLedger()).plan()
        def allowance = new SectionLedger(individualUnits: 0, individualCharacters: 0)

        when:
        def detached = MarkdownSource.detach(original, allowance)

        then:
        verifyAll {
            detached instanceof Detachment.Detached
            detached.retained() == new SectionCost(2, 3)
            allowance.requested.empty
        }
    }

    def 'detaches the slot offsets and transfers its emitted text independently of the parser'() {
        given:
        def original = slotPlan()
        def allowance = new SectionLedger(individualUnits: 3, individualCharacters: 6)
        assert original.parts.first().coordinates().any { it instanceof MarkdownPlanBuilder.SlotCoordinate }

        when:
        def detached = MarkdownSource.detach(original, allowance)

        then:
        detached instanceof Detachment.Detached
        def part = detached.section().parts.first()
        def result = MarkdownSource.compose(plan(''), [new PlacedSection(7, detached.section())], new SectionLedger())
        verifyAll {
            detached.retained() == new SectionCost(4, 7)
            allowance.admitted == [[1, 3], [1, 0], [1, 3]]
            part.coordinates()*.class == [MarkdownPlanBuilder.DetachedCoordinate]
            part.coordinates().collect { [it.ordinal(), it.start(), it.endExclusive()] } == [[3, 3, 7]]
            result.plan().parts.last().sectionOrdinal() == 7
            emit(result.plan()) == 'ab X cd'
            emit(original) == 'ab X cd'
        }
    }

    def 'detachment refuses before retaining an unfunded slice or handing back a cancelled section'() {
        given:
        def original = slotPlan()
        def allowance = new SectionLedger(individualUnits: units, individualCharacters: characters, cancelAfter: stop)

        when:
        def detached = MarkdownSource.detach(original, allowance)

        then:
        verifyAll {
            detached == expected
            allowance.admitted == admitted
            emit(original) == 'ab X cd'
        }

        where:
        units | characters | stop || expected                                                               | admitted
        3     | 6          | 0    || new Detachment.Cancelled()                                             | []
        3     | 6          | 1    || new Detachment.Cancelled()                                             | [[1, 3]]
        3     | 6          | 3    || new Detachment.Cancelled()                                             | [[1, 3], [1, 0], [1, 3]]
        2     | 5          | 4    || new Detachment.Limited(SectionCounter.PLAN_UNITS, SectionBound.INDIVIDUAL) | [[1, 3], [1, 0]]
        3     | 5          | 4    || new Detachment.Limited(SectionCounter.MARKDOWN_SOURCE_CHARACTERS, SectionBound.INDIVIDUAL) | [[1, 3], [1, 0]]
    }

    def 'an absent or empty appendix keeps the original plan and requires no new records'() {
        given:
        def main = plan('Only.')
        def allowance = new SectionLedger(individualUnits: 0)
        def sections = withEmpty ? [placed(0, '')] : []

        when:
        def result = MarkdownSource.compose(main, sections, allowance)

        then:
        verifyAll {
            result.plan().is(main)
            emit(result.plan()) == emit(main)
            allowance.requested.empty
        }

        where:
        withEmpty << [false, true]
    }

    def 'separates consecutive independent lists across input blocks and section ordinals'() {
        given:
        List<String> sources = ordered ? ['3. one', '7. two\n\n7. loose', '9. three'] :
                                         ['- one', '- two\n\n- loose', '- three']
        def inputs = sources.take(2).collect { new BlockInput.Parsed(parse(it)) }
        def main = MarkdownSource.planBlocks(inputs, new SectionLedger()).plan()
        def sections = [placed(1, ''), placed(2, sources.last()), placed(5, sources.first())]
        assert children(parse(sources.join('\n\n')).root()).size() == 1

        when:
        def result = MarkdownSource.compose(main, sections, new SectionLedger())

        then:
        def nodes = children(parse(emit(result.plan())).root())
        verifyAll {
            nodes*.class == [ordered ? OrderedList : BulletList] * 4
            nodes*.tight == [true, false, true, true]
            nodes.collect { children(it).collect { item -> item.firstChild.firstChild.literal } } ==
                    [['one'], ['two', 'loose'], ['three'], ['one']]
            nodes.collect { ordered ? it.markerDelimiter : it.marker } ==
                    (ordered ? ['.', ')', '.', ')'] : ['-', '+', '-', '+'])
            !ordered || nodes*.markerStartNumber == [3, 7, 9, 3]
            result.plan().parts*.sectionOrdinal() == [-1, 2, 5]
        }

        where:
        ordered << [false, true]
    }

    def 'allocates same-label footnotes per occurrence and emits their definitions after the last body'() {
        given:
        def main = plan('main[^x]\n\n[^x]: [main](/one)')
        def appendix = placed(2, 'other[^x] again[^x]\n\n[^x]: [other](/two)')
        def repeated = new PlacedSection(3, appendix.section())

        when:
        def result = MarkdownSource.compose(main, [appendix, repeated], new SectionLedger())

        then:
        String output = emit(result.plan())
        def nodes = descendants(parse(output).root())
        verifyAll {
            nodes.findAll { it instanceof FootnoteReference }*.label == ['1', '2', '2', '3', '3']
            nodes.findAll { it instanceof FootnoteDefinition }*.label == ['1', '2', '3']
            nodes.findAll { it instanceof Link }*.destination == ['/one', '/two', '/two']
            output.indexOf('[^1]:') > output.lastIndexOf('again')
            emit(result.plan()) == output
            emit(main).count('[^1]:') == 1
        }
    }

    def 'keeps two independent indented code blocks distinct across an empty section'() {
        given:
        def main = plan('    first')
        def sections = [placed(0, ''), placed(1, '    second')]
        assert children(parse('    first\n\n    second').root())*.class == [IndentedCodeBlock]

        when:
        def result = MarkdownSource.compose(main, sections, new SectionLedger())

        then:
        def nodes = children(parse(emit(result.plan())).root())
        verifyAll {
            nodes*.class == [IndentedCodeBlock, FencedCodeBlock]
            nodes*.literal == ['first\n', 'second\n']
        }
    }

    def 'composition accounts for the boundary before the tenth identity and checks cancellation before success'() {
        given:
        def main = plan((1..9).collect { "note[^n${it}]" }.join(' ') + '\n\n' +
                (1..9).collect { "[^n${it}]: note" }.join('\n\n'))
        def section = placed(4, 'again[^n] again[^n]\n\n[^n]: appendix')
        def allowance = new SectionLedger(individualUnits: units, batchUnits: batchUnits,
                individualCharacters: characters, batchCharacters: batchCharacters, cancelAfter: stop)

        when:
        def result = MarkdownSource.compose(main, [section], allowance)

        then:
        verifyAll {
            expected == null ? result instanceof Composition.Ready : result == expected
            allowance.admitted == admitted
            expected != null || emit(result.plan()).count('[^10]') == 3
            !emit(main).contains('[^10]')
        }

        where:
        units | batchUnits | characters | batchCharacters | stop || expected                                                                    | admitted
        2     | 2          | 2          | 2               | 3    || null                                                                        | [[1, 0], [1, 2]]
        1     | 2          | 1          | 0               | 3    || new Composition.Limited(SectionCounter.PLAN_UNITS, SectionBound.INDIVIDUAL)   | [[1, 0]]
        1     | 1          | 2          | 2               | 3    || new Composition.Limited(SectionCounter.PLAN_UNITS, SectionBound.BATCH)        | [[1, 0]]
        2     | 2          | 2          | 1               | 3    || new Composition.Limited(SectionCounter.MARKDOWN_SOURCE_CHARACTERS, SectionBound.BATCH) | [[1, 0]]
        2     | 2          | 1          | 2               | 3    || new Composition.Limited(SectionCounter.MARKDOWN_SOURCE_CHARACTERS, SectionBound.INDIVIDUAL) | [[1, 0]]
        2     | 2          | 2          | 2               | 0    || new Composition.Cancelled()                                                 | []
        2     | 2          | 2          | 2               | 1    || new Composition.Cancelled()                                                 | [[1, 0]]
        2     | 2          | 2          | 2               | 2    || new Composition.Cancelled()                                                 | [[1, 0], [1, 2]]
    }

    private static MarkdownSource.Plan slotPlan() {
        def tree = parse('ab slot cd')
        def at = locations(tree, [slot(3, 3, 7)]).first()
        MarkdownSource.plan(tree, [new MarkdownSource.Insertion.Text(at, 'X')], new SectionLedger()).plan()
    }

    private static MarkdownSource.Plan plan(String body) {
        MarkdownSource.plan(parse(body), [], new SectionLedger()).plan()
    }

    private static PlacedSection placed(int ordinal, String body) {
        def detached = MarkdownSource.detach(plan(body), new SectionLedger())
        assert detached instanceof Detachment.Detached
        new PlacedSection(ordinal, detached.section())
    }

    private static String emit(MarkdownSource.Plan plan) {
        def fragments = new StringBuilder()
        MarkdownSource.append(plan, { String text -> fragments.append(text) })
        fragments.toString()
    }
}
