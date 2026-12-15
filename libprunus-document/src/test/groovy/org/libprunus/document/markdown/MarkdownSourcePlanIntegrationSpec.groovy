package org.libprunus.document.markdown

import static org.libprunus.document.markdown.MarkdownSource.SectionBound.*
import static org.libprunus.document.markdown.MarkdownSource.SectionCounter.*
import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.*

import org.commonmark.ext.footnotes.FootnoteDefinition
import org.commonmark.ext.footnotes.FootnoteReference
import org.libprunus.document.markdown.MarkdownSource.BlockInput
import org.libprunus.document.markdown.MarkdownSource.Insertion
import org.libprunus.document.markdown.MarkdownSource.Result.Cancelled
import org.libprunus.document.markdown.MarkdownSource.Result.Limited
import org.libprunus.document.markdown.MarkdownSource.Result.Ready
import org.libprunus.document.markdown.fixture.SectionLedger
import org.libprunus.document.markdown.fixture.SectionLedger.Remaining
import spock.lang.Specification

class MarkdownSourcePlanIntegrationSpec extends Specification {
    private static final List<Long> BORROWED_RECORD = [1L, 0L]
    private static final int EMISSION_RECORD = 1
    private static final int COORDINATE_RECORD = 1
    private static final int BLOCK_EMISSION_AND_COORDINATE = EMISSION_RECORD + COORDINATE_RECORD
    private static final int BLOCK_BOUNDARY = 1
    private static final int TWO_LITERAL_BLOCK_RECORDS = 2 * BLOCK_EMISSION_AND_COORDINATE + BLOCK_BOUNDARY
    private static final int SPLIT_INSERTION_RECORDS = 2 * EMISSION_RECORD + COORDINATE_RECORD
    private static final int ONE_RECORD_SHORT = 1
    private static final List<String> PLAIN_VALUES = ['甲', '𠮷']
    private static final int PLAIN_VALUE_UTF16_UNITS = 3

    private enum Entry {
        TEMPLATE,
        BLOCKS

        MarkdownSource.Result plan(MarkdownTree tree, SectionLedger ledger) {
            switch (this) {
                case TEMPLATE -> MarkdownSource.plan(tree, [], ledger)
                case BLOCKS -> MarkdownSource.planBlocks([new BlockInput.Parsed(tree)], ledger)
            }
        }
    }

    private enum PlainEntry {
        TEXT_INSERTIONS,
        LITERAL_BLOCKS

        MarkdownSource.Result plan(SectionLedger ledger) {
            switch (this) {
                case TEXT_INSERTIONS -> {
                    def template = parse('slot slot')
                    def positions = locations(template, [slot(0, 0, 4), slot(1, 5, 9)])
                    MarkdownSource.plan(template,
                            positions.withIndex().collect { at, index -> new Insertion.Text(at, PLAIN_VALUES[index]) },
                            ledger)
                }
                case LITERAL_BLOCKS -> MarkdownSource.planBlocks(
                        PLAIN_VALUES.collect { new BlockInput.Literal(it) }, ledger)
            }
        }
    }

    private enum Stop {
        AT_ENTRY,
        AFTER_FIRST_RECORD,
        BEFORE_PUBLISHING,
        AFTER_PUBLISHING

        int after(int totalRecords) {
            switch (this) {
                case AT_ENTRY -> 0
                case AFTER_FIRST_RECORD -> 1
                case BEFORE_PUBLISHING -> totalRecords
                case AFTER_PUBLISHING -> totalRecords + 1
            }
        }
    }

    def 'charges each logical Markdown plan record exactly once in output order'() {
        given:
        List<BlockInput> blocks = [new BlockInput.Literal('甲'), new BlockInput.Literal('乙')]
        def ledger = new SectionLedger(individualUnits: TWO_LITERAL_BLOCK_RECORDS)

        when:
        def result = MarkdownSource.planBlocks(blocks, ledger)

        then:
        verifyAll {
            ledger.requested*.first() == [1L] * TWO_LITERAL_BLOCK_RECORDS
            ledger.admitted*.first() == [1L] * TWO_LITERAL_BLOCK_RECORDS
            ledger.individualUnits == 0
            result instanceof Ready
            fragments(result).join() == '甲\n\n乙'
        }
    }

    def 'refuses the final Markdown plan record when its unit does not fit'() {
        given:
        List<BlockInput> blocks = [new BlockInput.Literal('甲'), new BlockInput.Literal('乙')]
        int availableUnits = TWO_LITERAL_BLOCK_RECORDS - ONE_RECORD_SHORT
        def ledger = new SectionLedger(individualUnits: availableUnits)

        when:
        def result = MarkdownSource.planBlocks(blocks, ledger)

        then:
        verifyAll {
            ledger.requested*.first() == [1L] * TWO_LITERAL_BLOCK_RECORDS
            ledger.admitted*.first() == [1L] * availableUnits
            ledger.individualUnits == 0
            result == new Limited(PLAN_UNITS, INDIVIDUAL)
        }
    }

    def 'charges an inserted footnote identity once whether one or two references use it'() {
        given:
        def template = parse('before slot after')
        def at = locations(template, [slot(0, 7, 11)]).getFirst()
        def single = parse('note[^note]\n\n[^note]: Detail.')
        def repeated = parse('note[^note][^note]\n\n[^note]: Detail.')
        def control = new SectionLedger()
        def accepted = MarkdownSource.plan(template, [new Insertion.Markdown(at, single)], control)
        assert accepted instanceof Ready
        assert descendants(parse(fragments(accepted).join()).root()).count { it instanceof FootnoteReference } == 1
        assert control.admitted.any { it[0] == 1L && it[1] > 0L }
        def ledger = new SectionLedger()

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Markdown(at, repeated)], ledger)

        then:
        result instanceof Ready
        verifyAll {
            ledger.requested == control.requested
            ledger.admitted == control.admitted
            def nodes = descendants(parse(fragments(result).join()).root())
            nodes.count { it instanceof FootnoteDefinition } == 1
            nodes.count { it instanceof FootnoteReference } == 2
        }
    }

    def 'charges the tenth inserted footnote two characters for its label'() {
        given:
        def template = parse('before slot after')
        def at = locations(template, [slot(0, 7, 11)]).getFirst()
        List<Integer> notes = (1..10).toList()
        String source = notes.collect { "note[^n${it}]" }.join(' ') + '\n\n' +
                notes.collect { "[^n${it}]: Detail ${it}." }.join('\n\n')
        def value = parse(source)
        def ledger = new SectionLedger()

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Markdown(at, value)], ledger)

        then:
        result instanceof Ready
        def nodes = descendants(parse(fragments(result).join()).root())
        verifyAll {
            ledger.admitted*.last().findAll { it > 0 } == [1L] * 9 + [2L]
            nodes.findAll { it instanceof FootnoteReference }*.label == notes*.toString()
            nodes.findAll { it instanceof FootnoteDefinition }*.label == notes*.toString()
        }
    }

    def 'charges one emission per maximal same-mode range and splits it at real input boundaries'() {
        given:
        def ledger = new SectionLedger(individualUnits: recordCount)
        def blocks = texts.collect { new BlockInput.Literal(it) }

        when:
        def result = MarkdownSource.planBlocks(blocks, ledger)

        then:
        verifyAll {
            ledger.requested*.first() == [1L] * recordCount
            ledger.admitted*.first() == [1L] * recordCount
            result instanceof Ready
            fragments(result).join() == texts.join('\n\n')
        }

        where:
        [texts, recordCount] << literalRecordCases()
    }

    def 'refuses the last record for each same-mode range scenario when one unit short'() {
        given:
        int availableUnits = recordCount - ONE_RECORD_SHORT
        def ledger = new SectionLedger(individualUnits: availableUnits)
        def blocks = texts.collect { new BlockInput.Literal(it) }

        when:
        def result = MarkdownSource.planBlocks(blocks, ledger)

        then:
        verifyAll {
            ledger.requested*.first() == [1L] * recordCount
            ledger.admitted*.first() == [1L] * availableUnits
            result == new Limited(PLAN_UNITS, INDIVIDUAL)
        }

        where:
        [texts, recordCount] << literalRecordCases()
    }

    def 'splits a template emission at the slot even if the inserted text uses the same mode'() {
        given:
        def template = parse('甲slot乙')
        def at = locations(template, [slot(0, 1, 5)]).getFirst()
        def control = new SectionLedger()
        assert fragments(MarkdownSource.plan(template, [], control)).join() == '甲slot乙'
        def ledger = new SectionLedger(individualUnits: control.admitted.size() + SPLIT_INSERTION_RECORDS)

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Text(at, '𠮷')], ledger)

        then:
        result instanceof Ready
        verifyAll {
            fragments(result).join() == '甲𠮷乙'
            ledger.requested*.first() == control.admitted*.first() + [1L] * SPLIT_INSERTION_RECORDS
            ledger.admitted == ledger.requested
            ledger.individualUnits == 0
        }
    }

    def 'limits the next record before retention and preserves the governing counter and bound'() {
        given:
        def tree = parse('note[^note]\n\n[^note]: Detail.')
        def control = new SectionLedger()
        def accepted = entry.plan(tree, control)
        assert accepted instanceof Ready
        assert descendants(parse(fragments(accepted).join()).root()).count { it instanceof FootnoteReference } == 1
        int index = control.admitted.findIndexOf { it[0] == 1 && it[1] > 0 }
        assert index >= 0
        long characters = control.admitted[index][1]
        long prefixUnits = index
        def ledger = new SectionLedger()
        ledger.setRemaining(PLAN_UNITS, prefixUnits + (refusedCounter == PLAN_UNITS ? 0 : 1), remaining)
        ledger.setRemaining(MARKDOWN_SOURCE_CHARACTERS, characters - 1, remaining)
        long initialIndividualUnits = ledger.individualUnits
        long initialBatchUnits = ledger.batchUnits
        long initialIndividualCharacters = ledger.individualCharacters
        long initialBatchCharacters = ledger.batchCharacters

        when:
        def result = entry.plan(tree, ledger)

        then:
        verifyAll {
            result == new Limited(refusedCounter, remaining == Remaining.INDIVIDUAL_SMALLER ? INDIVIDUAL : BATCH)
            ledger.requested == control.admitted.take(index + 1)
            ledger.admitted == control.admitted.take(index)
            ledger.individualUnits == initialIndividualUnits - prefixUnits
            ledger.batchUnits == initialBatchUnits - prefixUnits
            ledger.individualCharacters == initialIndividualCharacters
            ledger.batchCharacters == initialBatchCharacters
        }

        where:
        [entry, refusedCounter, remaining] << [
            Entry.values().toList(), [PLAN_UNITS, MARKDOWN_SOURCE_CHARACTERS], Remaining.values().toList()
        ].combinations()
    }

    def 'accepts the exact total of both record allowances'() {
        given:
        def tree = parse('note[^note]\n\n[^note]: Detail.')
        def control = new SectionLedger()
        def accepted = entry.plan(tree, control)
        assert accepted instanceof Ready
        assert control.admitted.any { it[0] == 1L && it[1] > 0L }
        long units = control.admitted.sum { it[0] }
        long characters = control.admitted.sum { it[1] }
        def ledger = new SectionLedger(individualUnits: units, batchUnits: units,
                individualCharacters: characters, batchCharacters: characters)

        when:
        def result = entry.plan(tree, ledger)

        then:
        result instanceof Ready
        verifyAll {
            fragments(result) == fragments(accepted)
            ledger.requested == control.admitted
            ledger.admitted == control.admitted
            [ledger.individualUnits, ledger.batchUnits, ledger.individualCharacters, ledger.batchCharacters] == [0, 0, 0, 0]
        }

        where:
        entry << Entry.values().toList()
    }

    def 'refuses the first record when both allowances start at zero'() {
        given:
        def tree = parse('word')
        def ledger = new SectionLedger(individualUnits: 0, batchUnits: 0,
                individualCharacters: 0, batchCharacters: 0)

        when:
        def result = entry.plan(tree, ledger)

        then:
        verifyAll {
            result == new Limited(PLAN_UNITS, BATCH)
            ledger.requested == [BORROWED_RECORD]
            ledger.admitted.isEmpty()
            [ledger.individualUnits, ledger.batchUnits, ledger.individualCharacters, ledger.batchCharacters] == [0, 0, 0, 0]
        }

        where:
        entry << Entry.values().toList()
    }

    def 'cancels planning before the first record before a later record and before publishing the completed plan'() {
        given:
        def tree = parse('first\n\nsecond')
        def control = new SectionLedger()
        def accepted = entry.plan(tree, control)
        assert accepted instanceof Ready
        assert fragments(accepted).join() == 'first\n\nsecond'
        assert control.admitted.size() > 1
        int cancellationPoint = stop.after(control.admitted.size())
        def ledger = new SectionLedger(cancelAfter: cancellationPoint)

        when:
        def result = entry.plan(tree, ledger)

        then:
        verifyAll {
            ledger.requested == control.admitted.take(cancellationPoint)
            ledger.admitted == control.admitted.take(cancellationPoint)
            result == new Cancelled()
        }

        where:
        [entry, stop] << [Entry.values().toList(), [Stop.AT_ENTRY, Stop.AFTER_FIRST_RECORD, Stop.BEFORE_PUBLISHING]].combinations()
    }

    def 'publishes the full plan when cancellation would start after publication'() {
        given:
        def tree = parse('first\n\nsecond')
        def control = new SectionLedger()
        def accepted = entry.plan(tree, control)
        assert accepted instanceof Ready
        assert fragments(accepted).join() == 'first\n\nsecond'
        assert control.admitted.size() > 1
        int cancellationPoint = Stop.AFTER_PUBLISHING.after(control.admitted.size())
        def ledger = new SectionLedger(cancelAfter: cancellationPoint)

        when:
        def result = entry.plan(tree, ledger)

        then:
        verifyAll {
            ledger.requested == control.admitted
            ledger.admitted == control.admitted
            result instanceof Ready
            fragments(result) == fragments(accepted)
        }

        where:
        entry << Entry.values().toList()
    }

    def 'admits a batch of plain #entry values at the exact UTF-16 character allowance'() {
        given:
        def ledger = new SectionLedger(batchCharacters: PLAIN_VALUE_UTF16_UNITS)

        when:
        def result = entry.plan(ledger)

        then:
        result instanceof Ready
        verifyAll {
            fragments(result).join() == expectedSource
            ledger.admitted*.last().findAll { it > 0 } == [1L, 2L]
            ledger.batchCharacters == 0
        }

        where:
        entry                        || expectedSource
        PlainEntry.TEXT_INSERTIONS   || '甲 𠮷'
        PlainEntry.LITERAL_BLOCKS     || '甲\n\n𠮷'
    }

    def 'refuses a batch of plain #entry values one UTF-16 character over the allowance'() {
        given:
        def ledger = new SectionLedger(batchCharacters: PLAIN_VALUE_UTF16_UNITS - 1)

        when:
        def result = entry.plan(ledger)

        then:
        verifyAll {
            result == new Limited(MARKDOWN_SOURCE_CHARACTERS, BATCH)
            ledger.requested*.last().findAll { it > 0 } == [1L, 2L]
            ledger.admitted*.last().findAll { it > 0 } == [1L]
            ledger.batchCharacters == 1
        }

        where:
        entry << PlainEntry.values().toList()
    }

    def 'replays identical fragments without changing charges or the input tree'() {
        given:
        def template = parse('one slot then slot')
        String source = 'value[^note]\n\n[^note]: Detail.'
        def value = parse(source)
        def originalNodes = descendants(value.root())
        def originalDefinition = originalNodes.find { it instanceof FootnoteDefinition }
        def positions = locations(template, [slot(0, 4, 8), slot(1, 14, 18)])
        def ledger = new SectionLedger()
        def result = MarkdownSource.plan(template, positions.collect { new Insertion.Markdown(it, value) }, ledger)
        assert result instanceof Ready
        def initialRequests = ledger.requested.toList()
        def initialCharges = ledger.admitted.toList()

        when:
        List<String> first = fragments(result)
        List<String> replay = fragments(result)

        then:
        def nodes = descendants(parse(replay.join()).root())
        def definitions = nodes.findAll { it instanceof FootnoteDefinition }
        def references = nodes.findAll { it instanceof FootnoteReference }
        verifyAll {
            first == replay
            ledger.requested == initialRequests
            ledger.admitted == initialCharges
            descendants(value.root()) == originalNodes
            descendants(value.root()).find { it instanceof FootnoteDefinition }.is(originalDefinition)
            value.source() == source
            references*.label == definitions*.label
            definitions*.label.toSet().size() == 2
            definitions.collect { it.firstChild.firstChild.literal } == ['Detail.', 'Detail.']
        }
    }
    private static List<List> literalRecordCases() {
        [
            [['甲𠮷乙'], BLOCK_EMISSION_AND_COORDINATE],
            [['甲𠮷乙丁'], BLOCK_EMISSION_AND_COORDINATE],
            [['甲𠮷', '乙'], TWO_LITERAL_BLOCK_RECORDS]
        ]
    }
}
