package org.libprunus.document.markdown

import org.libprunus.document.markdown.fixture.RecordingMemberWork
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownNodeCountIntegrationSpec extends Specification {
    private static final List<String> ROOT_ONLY = ['Document']
    private static final List<String> PLAIN_TREE = ROOT_ONLY + ['Paragraph', 'Text']
    private static final long ROOT_COST = ROOT_ONLY.size()
    private static final long PLAIN_COST = PLAIN_TREE.size()

    private final RecordingMemberWork work = new RecordingMemberWork()

    private MarkdownBudget budgetWith(long nodes) {
        MarkdownLimits limits = MarkdownLimits.builder().maximumNodes(nodes).build()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.memberWork(work)
        budget
    }

    private static List<String> nodeKinds(root) {
        List<String> kinds = [root.class.simpleName]
        for (def child = root.firstChild; child != null; child = child.next) {
            kinds.addAll(nodeKinds(child))
        }
        kinds
    }

    def 'counts every node at the exact allowance and retains the complete tree'() {
        given:
        String source = 'word'
        MarkdownBudget budget = budgetWith(PLAIN_COST)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownTree tree = (result as MarkdownParse.Parsed).tree()
        verifyAll {
            nodeKinds(tree.root()) == PLAIN_TREE
            tree.root().firstChild.firstChild.literal == source
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            tree.tableCellBound() == 0
            budget.retainedSourceCharacters() == source.length()
            !budget.batchBound(MarkdownRefusal.NODE_LIMIT)
        }
    }

    def 'reports the governing node limit when a parsed tree outgrows its root allowance'() {
        given:
        MarkdownBudget budget = budgetWith(ROOT_COST)

        when:
        MarkdownParse result = MarkdownParsing.parse('word', budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.NODE_LIMIT)
            budget.batchBound(MarkdownRefusal.NODE_LIMIT) == false
            !budget.batchBound(MarkdownRefusal.SOURCE_LIMIT)
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }

    }

    def 'an empty source uses its one available root and retains no source characters'() {
        given:
        MarkdownBudget budget = budgetWith(ROOT_COST)

        when:
        MarkdownParse result = MarkdownParsing.parse('', budget)

        then:
        MarkdownTree tree = (result as MarkdownParse.Parsed).tree()
        verifyAll {
            nodeKinds(tree.root()) == ROOT_ONLY
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == 0
            tree.tableCellBound() == 0
            budget.retainedSourceCharacters() == 0
            !budget.batchBound(MarkdownRefusal.NODE_LIMIT)
        }
    }

    def 'checks the produced node limit independently for each parse sharing a budget'() {
        given:
        MarkdownBudget budget = budgetWith(PLAIN_COST)
        String firstSource = 'first'
        def first = MarkdownParsing.parse(firstSource, budget)
        assert first instanceof MarkdownParse.Parsed && nodeKinds(first.tree().root()) == PLAIN_TREE

        when:
        MarkdownParse result = MarkdownParsing.parse(secondSource, budget)

        then:
        verifyAll {
            (result instanceof MarkdownParse.Parsed) == fits
            if (result instanceof MarkdownParse.Parsed) {
                assert nodeKinds(result.tree().root()) == PLAIN_TREE
                assert result.tree().root().firstChild.firstChild.literal == secondSource
                assert !result.tree().root().is(first.tree().root())
            } else {
                assert result == new MarkdownParse.Refused(MarkdownRefusal.NODE_LIMIT)
            }
            !budget.batchBound(MarkdownRefusal.NODE_LIMIT)
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == firstSource.length() + secondSource.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == firstSource.length() + (fits ? secondSource.length() : 0)
        }

        where:
        secondSource || fits
        'second'     || true
        '*second*'   || false
    }

    def 'checks a later parsed root independently after refusing an oversized tree'() {
        given:
        MarkdownBudget budget = budgetWith(ROOT_COST)
        String oversized = 'word'
        assert MarkdownParsing.parse(oversized, budget) == new MarkdownParse.Refused(MarkdownRefusal.NODE_LIMIT)

        when:
        MarkdownParse result = MarkdownParsing.parse('', budget)

        then:
        result instanceof MarkdownParse.Parsed
        verifyAll {
            nodeKinds(result.tree().root()) == ROOT_ONLY
            !budget.batchBound(MarkdownRefusal.NODE_LIMIT)
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == oversized.length()
            budget.retainedSourceCharacters() == 0
        }
    }
}
