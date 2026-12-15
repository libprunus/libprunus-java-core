package org.libprunus.document.markdown

import ch.qos.logback.classic.Level
import org.commonmark.node.BlockQuote
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.libprunus.document.markdown.fixture.MarkdownSourceFixtures
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.slf4j.LoggerFactory
import spock.lang.ResourceLock
import spock.lang.Specification

class MarkdownBudgetIntegrationSpec extends Specification {
    private static final MarkdownLimits DEFAULT_LIMITS = MarkdownLimits.builder().build()
    private static final int SOURCE = DEFAULT_LIMITS.maximumSourceCharacters()
    private static final long TOTAL = DEFAULT_LIMITS.maximumTotalCharacters()
    private static final int NESTING = DEFAULT_LIMITS.maximumNesting()
    private static final long NODES = DEFAULT_LIMITS.maximumNodes()
    private static final String LAST_VALUE = 'x'
    private static final long DOCUMENT_NODE = 1
    private static final long NODES_PER_PARAGRAPH = MarkdownSourceFixtures.descendants(
            MarkdownSourceFixtures.parse(LAST_VALUE).root()).size()
    private static final int PARAGRAPHS_OVER_DEFAULT =
            Math.toIntExact(Math.floorDiv(NODES - DOCUMENT_NODE, NODES_PER_PARAGRAPH) + 1)
    private static final long OVER_DEFAULT_NODE_COUNT = DOCUMENT_NODE + PARAGRAPHS_OVER_DEFAULT * NODES_PER_PARAGRAPH

    def 'a per-value source allowance of #limit retains all #length submitted characters'() {
        given:
        String source = 'x' * (length - 1) + 'z'
        MarkdownBudget budget

        when:
        budget = budgetFor(MarkdownLimits.builder().maximumSourceCharacters(limit))
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        Node root = parsedTree(result).root()
        int textLength = root.firstChild.firstChild.literal.length()
        boolean preservedEnds = root.firstChild.firstChild.literal.with { startsWith('x') && endsWith('z') }
        verifyAll {
            textLength == length
            preservedEnds
            root.firstChild.next == null
            budget.retainedSourceCharacters() == length
        }

        where:
        limit      | length
        SOURCE     | SOURCE
        SOURCE + 1 | SOURCE + 1
    }

    def 'a #policy per-value source budget refuses the first excess character without retaining work'() {
        given:
        MarkdownLimits.Builder builder = MarkdownLimits.builder()
        if (limit != null) {
            builder.maximumSourceCharacters(limit)
        }
        MarkdownBudget budget = budgetFor(builder)

        when:
        MarkdownParse result = MarkdownParsing.parse('x' * length, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.SOURCE_LIMIT)
            budget.retainedSourceCharacters() == 0
        }

        where:
        policy    | limit || length
        'default' | null  || SOURCE + 1
        'lowered' | 16    || 17
    }

    def 'a raised cumulative source budget retains the value after small inputs spend the default total'() {
        given:
        MarkdownBudget budget

        when:
        budget = budgetFor(MarkdownLimits.builder().maximumTotalCharacters(TOTAL + 1))
        spendSource(budget, TOTAL, 4096)
        MarkdownParse result = MarkdownParsing.parse(LAST_VALUE, budget)

        then:
        Node paragraph = parsedTree(result).root().firstChild
        verifyAll {
            paragraph.firstChild.literal == LAST_VALUE
            paragraph.next == null
            budget.retainedSourceCharacters() == TOTAL + 1
        }
    }

    def 'a #policy cumulative source budget refuses the next small value without retaining it'() {
        given:
        MarkdownLimits.Builder builder = MarkdownLimits.builder()
        if (limit != null) {
            builder.maximumTotalCharacters(limit)
        }
        MarkdownBudget budget = budgetFor(builder)
        spendSource(budget, spent, smallerValueLength)

        when:
        MarkdownParse result = MarkdownParsing.parse(LAST_VALUE, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.SOURCE_LIMIT)
            budget.retainedSourceCharacters() == spent
            !budget.batchBound(MarkdownRefusal.SOURCE_LIMIT)
        }

        where:
        policy    | limit || spent | smallerValueLength
        'default' | null  || TOTAL | 4096
        'lowered' | 64L   || 64L   | 16
    }

    def 'a raised nesting allowance retains the quote beyond the default limit'() {
        given:
        int depth = NESTING + 1
        String source = NestedShape.QUOTES.markdown(depth)

        when:
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder().maximumNesting(depth))
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        int quoteDepth = 0
        Node block = parsedTree(result).root().firstChild
        while (block instanceof BlockQuote && block.next == null) {
            quoteDepth++
            block = block.firstChild
        }
        verifyAll {
            quoteDepth == depth
            block instanceof Paragraph
            block.firstChild.literal == 'item0'
            budget.retainedSourceCharacters() == source.length()
        }
    }

    def 'the #policy nesting allowance refuses excess #shape without retaining a tree'() {
        given:
        MarkdownLimits.Builder builder = MarkdownLimits.builder()
        if (limit != null) {
            builder.maximumNesting(limit)
        }
        MarkdownBudget budget = word
                ? MarkdownBudget.forWord(builder.build(), { false })
                : budgetFor(builder)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.NESTING_LIMIT)
            budget.retainedSourceCharacters() == 0
        }

        where:
        policy    | limit   | shape              | word  || source
        'default' | null    | 'quotes'           | false || NestedShape.QUOTES.markdown(NESTING + 1)
        'lowered' | 2       | 'quotes'           | false || NestedShape.QUOTES.markdown(3)
        'default' | null    | 'Word list levels' | true  || NestedShape.BULLET_LISTS.markdown(MarkdownLimits.LIST_DEPTH + 1)
        'default' | null    | 'parser frames'    | false || NestedShape.footnoteDefinitions(MarkdownLimits.PARSER_NESTING - 2)
    }

    def 'a raised node allowance retains a tree larger than the default'() {
        given:
        String source = 'x\n\n' * PARAGRAPHS_OVER_DEFAULT
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder()
                .maximumSourceCharacters(source.length()).maximumNodes(OVER_DEFAULT_NODE_COUNT))

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        Node root = parsedTree(result).root()
        int paragraphs = 0
        for (Node paragraph = root.firstChild; paragraph != null; paragraph = paragraph.next) {
            assert paragraph.firstChild.literal == 'x'
            paragraphs++
        }
        verifyAll {
            paragraphs == PARAGRAPHS_OVER_DEFAULT
            budget.retainedSourceCharacters() == source.length()
        }
    }

    def 'a #policy node budget refuses a real paragraph tree without retaining it'() {
        given:
        String source = 'x\n\n' * paragraphs
        MarkdownLimits.Builder builder = MarkdownLimits.builder().maximumSourceCharacters(source.length())
        if (limit != null) {
            builder.maximumNodes(limit)
        }
        MarkdownBudget budget = budgetFor(builder)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.NODE_LIMIT)
            budget.retainedSourceCharacters() == 0
            !budget.batchBound(MarkdownRefusal.NODE_LIMIT)
        }

        where:
        policy    | limit || paragraphs
        'default' | null  || PARAGRAPHS_OVER_DEFAULT
        'lowered' | 2L    || 1
    }

    @ResourceLock('org.libprunus.document')
    def 'a source refusal emits one redacted DEBUG event and acceptance emits none (#fits)'() {
        given:
        String source = '[private-marker](https://example.invalid/private-path)'
        int limit = source.length() - (fits ? 0 : 1)
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder().maximumSourceCharacters(limit))
        RefusalLog capture = new RefusalLog()
        LoggerFactory.getLogger(MarkdownRefusal).debug('capture probe')
        assert capture.events() == [[MarkdownRefusal.name, Level.DEBUG, 'capture probe', null]]
        capture.clear()

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownRefusal refusal = result instanceof MarkdownParse.Refused ? result.reason() : null
        List events = capture.events()
        verifyAll {
            refusal == expectedRefusal
            (result instanceof MarkdownParse.Parsed) == fits
            budget.retainedSourceCharacters() == (fits ? source.length() : 0)
            events == expectedEvents
        }

        cleanup:
        capture?.close()

        where:
        fits  || expectedRefusal              | expectedEvents
        true  || null                         | []
        false || MarkdownRefusal.SOURCE_LIMIT | [[MarkdownRefusal.name, Level.DEBUG, 'Markdown refused: rule=SOURCE_LIMIT stage=SOURCE_ADMISSION', null]]
    }

    private static MarkdownBudget budgetFor(MarkdownLimits.Builder builder) {
        MarkdownBudget.create(builder.build(), { false })
    }

    private static MarkdownTree parsedTree(MarkdownParse result) {
        assert result instanceof MarkdownParse.Parsed
        result.tree()
    }

    private static void spendSource(MarkdownBudget budget, long characters, int valueLength) {
        String value = 'x' * valueLength
        for (long offset = 0; offset < characters; offset += valueLength) {
            assert MarkdownParsing.parse(value, budget) instanceof MarkdownParse.Parsed
        }
        assert budget.retainedSourceCharacters() == characters
    }

}
