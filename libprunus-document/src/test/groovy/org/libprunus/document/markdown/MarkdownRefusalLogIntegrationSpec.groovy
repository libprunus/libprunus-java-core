package org.libprunus.document.markdown

import ch.qos.logback.classic.Level
import org.libprunus.document.markdown.fixture.CancellationAt
import org.libprunus.document.markdown.fixture.MarkdownBudgetCase
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.markdown.fixture.RecordingMemberWork
import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.ResourceLock
import spock.lang.Specification

@ResourceLock('org.libprunus.document')
class MarkdownRefusalLogIntegrationSpec extends Specification {
    private static final MarkdownLimits LIMITS = MarkdownLimits.builder().build()
    private static final String PRIVATE_TEXT = MarkdownBudgetCase.MARKER

    def 'a tight member #counter allowance logs its own rule and retains no tree'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(LIMITS, { false })
        MarkdownBudget.Work limitedCounter = counter
        budget.memberWork(new MarkdownBudget.MemberWork() {
            @Override
            long remaining(MarkdownBudget.Work work) {
                work == limitedCounter ? 0L : Long.MAX_VALUE
            }

            @Override
            void charge(MarkdownBudget.Work work, long units) {
                assert work != limitedCounter || units == 0
            }
        })
        RefusalLog log = new RefusalLog()

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(reason)
            budget.retainedSourceCharacters() == 0L
            log.events() == event(message)
        }

        cleanup:
        log?.close()

        where:
        counter                               | source                   || reason                     | message
        MarkdownBudget.Work.SOURCE_CHARACTERS | PRIVATE_TEXT             || MarkdownRefusal.SOURCE_LIMIT | 'Markdown refused: rule=MEMBER_SOURCE_CHARACTERS stage=SOURCE_ADMISSION'
        MarkdownBudget.Work.TABLE_CELLS       | MarkdownBudgetCase.TABLE || MarkdownRefusal.TABLE_LIMIT  | 'Markdown refused: rule=MEMBER_TABLE_CELLS stage=TABLE_PREFLIGHT'
    }

    def 'a tight retained source allowance logs the retention rule and retains no tree'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(LIMITS, { false })
        budget.constrainRetainedSourceCharacters(0L)
        RefusalLog log = new RefusalLog()

        when:
        MarkdownParse result = MarkdownParsing.parse(PRIVATE_TEXT, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.SOURCE_LIMIT)
            budget.batchBound(MarkdownRefusal.SOURCE_LIMIT)
            budget.retainedSourceCharacters() == 0L
            log.events() == event('Markdown refused: rule=RETAINED_SOURCE_CHARACTERS stage=SOURCE_ADMISSION')
        }

        cleanup:
        log?.close()
    }

    def 'a negative retained allowance emits one configuration refusal'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(LIMITS, { false })
        budget.constrainRetainedSourceCharacters(0L)
        RefusalLog log = new RefusalLog()

        when:
        budget.constrainRetainedSourceCharacters(-1L)

        then:
        thrown(IllegalArgumentException)
        verifyAll {
            budget.retainedSourceCharacters() == 0L
            log.events() == event('Markdown refused: rule=RETAINED_ALLOWANCE stage=CONFIGURE')
        }

        cleanup:
        log?.close()
    }

    def 'a rejected allowance update leaves the earlier retained source bound in force'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(LIMITS, { false })
        budget.constrainRetainedSourceCharacters(0L)
        try {
            budget.constrainRetainedSourceCharacters(-1L)
            throw new AssertionError('The negative allowance was accepted')
        } catch (IllegalArgumentException ignored) {
        }

        when:
        MarkdownParse result = MarkdownParsing.parse(PRIVATE_TEXT, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.SOURCE_LIMIT)
            budget.batchBound(MarkdownRefusal.SOURCE_LIMIT)
            budget.retainedSourceCharacters() == 0L
        }
    }

    def 'the #boundary nesting guard logs only actual refusals and retains only accepted trees'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder().maximumNesting(limit).build()
        MarkdownBudget budget = word ? MarkdownBudget.forWord(limits, { false }) : MarkdownBudget.create(limits, { false })
        RefusalLog log = new RefusalLog()

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result.class == expectedType
            if (result instanceof MarkdownParse.Refused) {
                assert result.reason() == MarkdownRefusal.NESTING_LIMIT
            }
            budget.retainedSourceCharacters() == (expectedType == MarkdownParse.Parsed ? source.length() : 0L)
            log.events() == events
        }

        cleanup:
        log?.close()

        where:
        boundary               | limit                         | word  | source                                                          || expectedType | events
        'Word list'            | MarkdownLimits.PARSER_NESTING | true  | NestedShape.BULLET_LISTS.markdown(MarkdownLimits.LIST_DEPTH + 1) || MarkdownParse.Refused | event('Markdown refused: rule=LIST_DEPTH stage=DEPTH_PREFLIGHT')
        'CommonMark blocks'    | MarkdownLimits.PARSER_NESTING | false | NestedShape.QUOTES.markdown(MarkdownLimits.PARSER_NESTING)        || MarkdownParse.Parsed  | []
        'CommonMark inlines'   | MarkdownLimits.PARSER_NESTING | false | '[' * (MarkdownLimits.PARSER_NESTING + 1) + PRIVATE_TEXT + '](/link)' || MarkdownParse.Parsed  | []
        'configured inlines'   | 1                             | false | '**_' + PRIVATE_TEXT + '_**'                                    || MarkdownParse.Refused | event('Markdown refused: rule=NESTING_LIMIT stage=SYNTAX_TREE')
    }

    def 'cancellation at #stage emits one redacted event and retains no tree'() {
        given:
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(LIMITS, stage.signal(work))
        budget.memberWork(work)
        RefusalLog log = new RefusalLog()

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.CANCELLED)
            budget.retainedSourceCharacters() == 0L
            log.events() == event(message)
        }

        cleanup:
        log?.close()

        where:
        stage                           | source                          || message
        CancellationAt.SOURCE_ADMISSION | MarkdownBudgetCase.TABLE        || 'Markdown refused: rule=CANCELLED stage=SOURCE_ADMISSION'
        CancellationAt.COMMONMARK_PARSE | MarkdownBudgetCase.TABLE        || 'Markdown refused: rule=CANCELLED stage=COMMONMARK_PARSE'
        CancellationAt.SYNTAX_TREE      | MarkdownBudgetCase.TABLE        || 'Markdown refused: rule=CANCELLED stage=SYNTAX_TREE'
        CancellationAt.FOOTNOTE_REFERENCES | 'a[^n] a[^n]\n\n[^n]: note' || 'Markdown refused: rule=CANCELLED stage=SYNTAX_TREE'
    }

    def 'a potential table beyond the parser cell counter is refused before allocating the syntax tree'() {
        given:
        int columns = 46_341
        int lines = columns
        long potentialCells = (long) columns * lines
        assert potentialCells > Integer.MAX_VALUE
        String source = ('a|' * columns) + '\n' + ('-|' * columns) + ('\nx|y' * (lines - 2))
        MarkdownLimits limits = MarkdownLimits.builder()
                .maximumSourceCharacters(source.length())
                .maximumTableCells(potentialCells)
                .build()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        RefusalLog log = new RefusalLog()

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.TABLE_LIMIT)
            budget.remainingTableCells() == potentialCells
            budget.retainedSourceCharacters() == 0L
            log.events() == event('Markdown refused: rule=PARSER_TABLE_CELLS stage=TABLE_PREFLIGHT')
        }

        cleanup:
        log?.close()
    }

    private static List<List<Object>> event(String message) {
        [[MarkdownRefusal.name, Level.DEBUG, message, null]]
    }
}
