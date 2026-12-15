package org.libprunus.document.markdown

import org.libprunus.document.markdown.fixture.RecordingMemberWork
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownBudgetSpec extends Specification {
    private static final MarkdownLimits DEFAULT_LIMITS = MarkdownLimits.builder().build()
    private static final String TABLE = 'a|b\n-|- \nc|d'
    private static final long TABLE_BOUND = 6L

    def 'admits source depth nodes and table cells within the limits and charges source and table work'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder()
                .maximumSourceCharacters(sourceLimit)
                .maximumNesting(nestingLimit)
                .maximumNodes(nodeLimit)
                .maximumTableCells(tableLimit)
                .build()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result instanceof MarkdownParse.Parsed
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == expectedTableCells
            budget.retainedSourceCharacters() == source.length()
        }

        where:
        source | sourceLimit                                  | nestingLimit                         | nodeLimit                           | tableLimit                                || expectedTableCells
        ''     | DEFAULT_LIMITS.maximumSourceCharacters()    | DEFAULT_LIMITS.maximumNesting()      | DEFAULT_LIMITS.maximumNodes()       | DEFAULT_LIMITS.maximumTableCells()       || 0
        'x'    | 1                                            | DEFAULT_LIMITS.maximumNesting()      | DEFAULT_LIMITS.maximumNodes()       | DEFAULT_LIMITS.maximumTableCells()       || 0
        'x'    | DEFAULT_LIMITS.maximumSourceCharacters()    | DEFAULT_LIMITS.maximumNesting()      | 3                                   | DEFAULT_LIMITS.maximumTableCells()       || 0
        '> x'  | DEFAULT_LIMITS.maximumSourceCharacters()    | 1                                    | DEFAULT_LIMITS.maximumNodes()       | DEFAULT_LIMITS.maximumTableCells()       || 0
        TABLE  | DEFAULT_LIMITS.maximumSourceCharacters()    | DEFAULT_LIMITS.maximumNesting()      | DEFAULT_LIMITS.maximumNodes()       | TABLE_BOUND                               || TABLE_BOUND
    }

    def 'refuses an over-budget source node depth or table without retaining a partial tree'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder()
                .maximumSourceCharacters(sourceLimit)
                .maximumNesting(nestingLimit)
                .maximumNodes(nodeLimit)
                .maximumTableCells(tableLimit)
                .build()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(expectedReason)
            budget.retainedSourceCharacters() == 0
        }

        where:
        source   | sourceLimit                               | nestingLimit                    | nodeLimit                       | tableLimit                          || expectedReason
        'xx'     | 1                                         | DEFAULT_LIMITS.maximumNesting() | DEFAULT_LIMITS.maximumNodes()   | DEFAULT_LIMITS.maximumTableCells() || MarkdownRefusal.SOURCE_LIMIT
        'x'      | DEFAULT_LIMITS.maximumSourceCharacters() | DEFAULT_LIMITS.maximumNesting() | 2                               | DEFAULT_LIMITS.maximumTableCells() || MarkdownRefusal.NODE_LIMIT
        '> > x'  | DEFAULT_LIMITS.maximumSourceCharacters() | 1                               | DEFAULT_LIMITS.maximumNodes()   | DEFAULT_LIMITS.maximumTableCells() || MarkdownRefusal.NESTING_LIMIT
        TABLE    | DEFAULT_LIMITS.maximumSourceCharacters() | DEFAULT_LIMITS.maximumNesting() | DEFAULT_LIMITS.maximumNodes()   | TABLE_BOUND - 1                     || MarkdownRefusal.TABLE_LIMIT
    }

    def 'a member allowance at the unit cost parses and charges that counter exactly'() {
        given:
        assert cost < callLimit
        RecordingMemberWork work = new RecordingMemberWork(counter, cost)
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result instanceof MarkdownParse.Parsed
            work.total(counter) == cost
            work.remaining(counter) == 0
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == expectedTableCells
            budget.retainedSourceCharacters() == source.length()
        }

        where:
        counter                                 | source | cost         | callLimit                                  || expectedTableCells
        MarkdownBudget.Work.SOURCE_CHARACTERS    | 'x'    | 'x'.length() | DEFAULT_LIMITS.maximumSourceCharacters()   || 0
        MarkdownBudget.Work.TABLE_CELLS          | TABLE  | TABLE_BOUND  | DEFAULT_LIMITS.maximumTableCells()        || TABLE_BOUND
    }

    def 'a member allowance one below the unit cost refuses before charging that or any later counter'() {
        given:
        assert cost - 1 < callLimit
        RecordingMemberWork work = new RecordingMemberWork(counter, cost - 1)
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(expectedReason)
            work.total(counter) == 0
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == expectedSourceCharge
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
            !budget.batchBound(expectedReason)
        }

        where:
        counter                                 | source | cost         | callLimit                                  || expectedReason              | expectedSourceCharge
        MarkdownBudget.Work.SOURCE_CHARACTERS    | 'x'    | 'x'.length() | DEFAULT_LIMITS.maximumSourceCharacters()   || MarkdownRefusal.SOURCE_LIMIT | 0
        MarkdownBudget.Work.TABLE_CELLS          | TABLE  | TABLE_BOUND  | DEFAULT_LIMITS.maximumTableCells()        || MarkdownRefusal.TABLE_LIMIT  | TABLE.length()
    }

    def 'a spent cumulative allowance refuses the next parse of the same kind'() {
        given:
        MarkdownLimits limits = switch (expectedReason) {
            case MarkdownRefusal.SOURCE_LIMIT ->
                MarkdownLimits.builder().maximumTotalCharacters(source.length()).build()
            case MarkdownRefusal.TABLE_LIMIT ->
                MarkdownLimits.builder().maximumTableCells(TABLE_BOUND).build()
            default -> throw new AssertionError(expectedReason)
        }
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        MarkdownParse first = MarkdownParsing.parse(source, budget)
        assert first instanceof MarkdownParse.Parsed
        long sourceBefore = budget.retainedSourceCharacters()

        when:
        MarkdownParse next = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            next == new MarkdownParse.Refused(expectedReason)
            budget.retainedSourceCharacters() == sourceBefore
        }

        where:
        source || expectedReason
        'x'    || MarkdownRefusal.SOURCE_LIMIT
        TABLE  || MarkdownRefusal.TABLE_LIMIT
    }

    def 'a fresh budget accepts a unit after another call has exhausted its allowance'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder().maximumTotalCharacters(source.length()).build()
        MarkdownBudget spent = MarkdownBudget.create(limits, { false })
        assert MarkdownParsing.parse(source, spent) instanceof MarkdownParse.Parsed
        assert MarkdownParsing.parse(source, spent) == new MarkdownParse.Refused(MarkdownRefusal.SOURCE_LIMIT)
        MarkdownBudget fresh = MarkdownBudget.create(limits, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, fresh)

        then:
        verifyAll {
            result instanceof MarkdownParse.Parsed
            fresh.retainedSourceCharacters() == source.length()
            spent.retainedSourceCharacters() == source.length()
        }

        where:
        source << ['x', 'word']
    }

    def 'retains source from an affordable parse without reporting a batch refusal'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder()
                .maximumSourceCharacters(sourceLimit)
                .maximumNodes(nodeLimit)
                .build()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.constrainRetainedSourceCharacters(remaining)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result instanceof MarkdownParse.Parsed
            budget.retainedSourceCharacters() == source.length()
            !budget.batchBound(MarkdownRefusal.SOURCE_LIMIT)
            !budget.batchBound(MarkdownRefusal.NODE_LIMIT)
        }

        where:
        source | sourceLimit | nodeLimit | remaining
        ''     | 1           | 3         | 0
        'ab'   | 2           | 3         | 2
    }

    def 'reports whether the retained source allowance governed the actual refusal'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder()
                .maximumSourceCharacters(sourceLimit)
                .maximumNodes(nodeLimit)
                .build()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.constrainRetainedSourceCharacters(remaining)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(expectedReason)
            budget.batchBound(expectedReason) == expectedBatchBound
            !budget.batchBound(otherReason)
            budget.retainedSourceCharacters() == 0
        }

        where:
        source | sourceLimit | nodeLimit | remaining || expectedReason               | expectedBatchBound | otherReason
        'ab'   | 1           | 3         | 2         || MarkdownRefusal.SOURCE_LIMIT   | false              | MarkdownRefusal.NODE_LIMIT
        'ab'   | 2           | 3         | 1         || MarkdownRefusal.SOURCE_LIMIT   | true               | MarkdownRefusal.NODE_LIMIT
        'ab'   | 1           | 3         | 1         || MarkdownRefusal.SOURCE_LIMIT   | true               | MarkdownRefusal.NODE_LIMIT
    }

    def 'a negative retained allowance is rejected without changing retained counters'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        assert MarkdownParsing.parse('x', budget) instanceof MarkdownParse.Parsed
        long sourceBefore = budget.retainedSourceCharacters()

        when:
        budget.constrainRetainedSourceCharacters(-1)

        then:
        thrown(IllegalArgumentException)
        verifyAll {
            budget.retainedSourceCharacters() == sourceBefore
            !budget.batchBound(MarkdownRefusal.SOURCE_LIMIT)
            !budget.batchBound(MarkdownRefusal.NODE_LIMIT)
        }

    }

    def 'a rejected negative retained allowance leaves the following parse available'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        assert MarkdownParsing.parse('x', budget) instanceof MarkdownParse.Parsed
        long sourceBefore = budget.retainedSourceCharacters()
        when:
        budget.constrainRetainedSourceCharacters(-1)

        then:
        thrown(IllegalArgumentException)

        when:
        MarkdownParse result = MarkdownParsing.parse('x', budget)

        then:
        verifyAll {
            result instanceof MarkdownParse.Parsed
            budget.retainedSourceCharacters() == sourceBefore + 'x'.length()
            !budget.batchBound(MarkdownRefusal.SOURCE_LIMIT)
            !budget.batchBound(MarkdownRefusal.NODE_LIMIT)
        }

    }
}
