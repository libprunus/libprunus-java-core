package org.libprunus.document.markdown

import org.commonmark.ext.footnotes.FootnoteReference
import org.commonmark.node.Image
import org.commonmark.node.Node
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownScanSpec extends Specification {
    private static final MarkdownLimits DEFAULT_LIMITS = MarkdownLimits.builder().build()
    private enum LabelScenario {
        OUTER_SPACES,
        TRAILING_SPACES,
        LOWERCASE,
        SHARP_S,
        MIXED_CASE
    }

    private static String nestedEmphasis(int depth) {
        return '*a '.repeat(depth) + 'leaf' + ' b*'.repeat(depth)
    }

    private static Node treeOf(String markdown) {
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        MarkdownParse.Parsed parsed = MarkdownParsing.parse(markdown, budget) as MarkdownParse.Parsed
        parsed.tree().root()
    }

    private static MarkdownScan.Outcome scanOf(String markdown, int maximumNesting) {
        MarkdownScan.forTree(treeOf(markdown))
                .maximumNesting(maximumNesting)
                .maximumNodes(DEFAULT_LIMITS.maximumNodes())
                .cancelledWhen({ false })
                .build()
                .scan()
    }

    private static MarkdownScan.Outcome.Complete completeOf(
            String markdown, int maximumNesting) {
        MarkdownScan.Outcome outcome = scanOf(markdown, maximumNesting)
        assert outcome instanceof MarkdownScan.Outcome.Complete
        outcome as MarkdownScan.Outcome.Complete
    }

    def 'indexes bound footnotes once'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse('a[^a] b[^a]\n\n[^a]: Note.', budget)

        then:
        MarkdownTree tree = (result as MarkdownParse.Parsed).tree()
        verifyAll {
            tree.referencedDefinitions().keySet() == ['a'] as Set
            tree.referencedDefinitions()['a'].label == 'a'
            tree.holdsFootnotes()
        }
    }

    def 'ignores image alt references while retaining visible references'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownTree tree = (result as MarkdownParse.Parsed).tree()
        Node image = tree.root().firstChild.firstChild
        verifyAll {
            image instanceof Image
            image.firstChild.next instanceof FootnoteReference
            tree.referencedDefinitions().keySet() == expectedDefinitions
            tree.holdsFootnotes() == expectedFootnotes
        }

        where:
        source                                                  || expectedDefinitions | expectedFootnotes
        '![see[^a]](i.png)\n\n[^a]: note'                       || [] as Set           | false
        '![see[^a]](i.png) visible[^a]\n\n[^a]: note'           || ['a'] as Set        | true
    }

    def 'refuses a node allowance exceeded by an image or an unused definition'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder().maximumNodes(1).build()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.NODE_LIMIT)
            budget.retainedSourceCharacters() == 0
        }

        where:
        source << ['![alt](image.png)', '[^a]: Unused.']
    }

    def 'accepts inline nesting at the scan limit and reports one deeper level'() {
        given:
        String atLimit = nestedEmphasis(limit)
        String overLimit = nestedEmphasis(limit + 1)

        when:
        MarkdownScan.Outcome accepted = scanOf(atLimit, limit)
        MarkdownScan.Outcome refused = scanOf(overLimit, limit)

        then:
        verifyAll {
            accepted instanceof MarkdownScan.Outcome.Complete
            refused instanceof MarkdownScan.Outcome.TooDeep
        }

        where:
        limit << [1, 2, 3]
    }

    def 'a value without footnotes has no definitions or references'() {
        when:
        MarkdownScan.Outcome outcome =
                scanOf('# Title\n\nPlain *text* and [a link](https://example.org/x).', 3)

        then:
        MarkdownScan.Outcome.Complete complete = outcome as MarkdownScan.Outcome.Complete
        verifyAll {
            complete.referenced().isEmpty()
            complete.references() == 0
        }
    }

    def 'a reference is resolved to the first definition of its label wherever it stands whatever the case of the label'() {
        when:
        MarkdownScan.Outcome.Complete complete = completeOf(
                'x[^A] y[^b]\n\n> [^a]: quoted\n\n- [^B]: listed\n\n[^A]: again\n\n[^b]: again too',
                3)

        then:
        verifyAll {
            complete.referenced().keySet() == ['A', 'b'] as Set
            complete.referenced()['A'].label == 'a'
            complete.referenced()['b'].label == 'B'
        }
    }

    def 'indexes the definition bound by the parser for #scenario'() {
        when:
        MarkdownScan.Outcome.Complete complete =
                completeOf("x[^${reference}]\n\n[^${definition}]: Note.", 3)

        then:
        verifyAll {
            complete.references() == 1
            complete.referenced().keySet() == [reference] as Set
            complete.referenced()[reference].label == definition
        }

        where:
        scenario                      | reference | definition
        LabelScenario.OUTER_SPACES    | ' 1 '     | '1'
        LabelScenario.TRAILING_SPACES | '1  '     | '1'
        LabelScenario.LOWERCASE       | 'ss'      | 'SS'
        LabelScenario.SHARP_S         | 'ß'       | 'SS'
        LabelScenario.MIXED_CASE      | 'Ab'      | 'aB'
    }

    def 'a reference is counted for the definition of its label and a label with no definition is no reference'() {
        when:
        MarkdownScan.Outcome.Complete complete = completeOf(
                'x[^a] y[^A] z[^missing]\n\n| t |\n|---|\n| c[^a] |\n\n[^a]: Note.',
                3)

        then:
        verifyAll {
            complete.references() == 3
            complete.referenced()['a'].is(complete.referenced()['A'])
        }
    }

    def 'an indexed tree with a missing bound definition yields no scan result'() {
        given:
        String source = 'a[^a]\n\n[^a]: First.\n\n[^b]: Second.'
        Node tree = treeOf(source)
        tree.firstChild.next.unlink()
        MarkdownScan.Outcome outcome = null

        when:
        outcome = MarkdownScan.forTree(tree)
                .maximumNesting(3)
                .maximumNodes(DEFAULT_LIMITS.maximumNodes())
                .cancelledWhen({ false })
                .build()
                .scan()

        then:
        thrown(NullPointerException)
        outcome == null
    }

    def 'a reference written inside a definition is not counted'() {
        when:
        MarkdownScan.Outcome.Complete complete =
                completeOf('Alpha[^a].\n\n[^a]: See[^b].\n\n[^b]: Second.', 3)

        then:
        verifyAll {
            complete.references() == 1
        }
    }

    def 'repeated references share one multiline definition across line endings and blank lines'() {
        when:
        MarkdownScan.Outcome.Complete complete =
                completeOf('a[^1] b[^1] c[^1]\n\n' + definition, 3)

        then:
        verifyAll {
            complete.references() == 3
            complete.referenced().keySet() == ['1'] as Set
        }

        where:
        definition << [
            '[^1]: one',
            '[^1]: one\n    two',
            '[^1]: one\r\n    two',
            '[^1]: one\n\n    two',
            '[^1]: one\n\n\n    two\n\n    three'
        ]
    }

    def 'a definition nobody references copies nothing'() {
        when:
        MarkdownScan.Outcome.Complete complete =
                completeOf('Alpha.\n\n[^1]: Unused.', 3)

        then:
        verifyAll {
            complete.referenced().isEmpty()
            complete.references() == 0
        }
    }

    def 'rejects excess inline nesting inside a footnote definition'() {
        given:
        String source = 'a[^1]\n\n[^1]: ' + nestedEmphasis(2)
        Node tree = treeOf(source)

        when:
        MarkdownScan.Outcome outcome = MarkdownScan.forTree(tree)
                .maximumNesting(1)
                .maximumNodes(DEFAULT_LIMITS.maximumNodes())
                .cancelledWhen({ false })
                .build()
                .scan()

        then:
        outcome instanceof MarkdownScan.Outcome.TooDeep
    }

    def 'excess inline nesting stops the scan before the next cancellation check'() {
        given:
        String source = nestedEmphasis(2) + ('\n\nLater.' * MarkdownScan.@CANCELLATION_INTERVAL)
        Node tree = treeOf(source)
        int cancellationChecks = 0

        when:
        MarkdownScan.Outcome outcome = MarkdownScan.forTree(tree)
                .maximumNesting(1)
                .maximumNodes(DEFAULT_LIMITS.maximumNodes())
                .cancelledWhen({ ++cancellationChecks > 1 })
                .build()
                .scan()

        then:
        verifyAll {
            outcome instanceof MarkdownScan.Outcome.TooDeep
            cancellationChecks == 1
        }
    }

    def 'counts only list blocks against the list depth limit whatever quotes lie between them'() {
        given:
        Node tree = treeOf(shape.markdown(depth))

        when:
        MarkdownScan.Outcome outcome = MarkdownScan.forTree(tree)
                .maximumNesting(DEFAULT_LIMITS.maximumNesting())
                .maximumListDepth(MarkdownLimits.LIST_DEPTH)
                .maximumNodes(DEFAULT_LIMITS.maximumNodes())
                .cancelledWhen({ false })
                .build()
                .scan()

        then:
        verifyAll {
            (outcome instanceof MarkdownScan.Outcome.Complete) == fits
            (outcome instanceof MarkdownScan.Outcome.ListsTooDeep) == !fits
        }

        where:
        shape                        | depth                             || fits
        NestedShape.BULLET_LISTS     | MarkdownLimits.LIST_DEPTH - 1     || true
        NestedShape.BULLET_LISTS     | MarkdownLimits.LIST_DEPTH         || true
        NestedShape.BULLET_LISTS     | MarkdownLimits.LIST_DEPTH + 1     || false
        NestedShape.ORDERED_LISTS    | MarkdownLimits.LIST_DEPTH         || true
        NestedShape.ORDERED_LISTS    | MarkdownLimits.LIST_DEPTH + 1     || false
        NestedShape.LISTS_AND_QUOTES | 2 * MarkdownLimits.LIST_DEPTH - 1 || true
        NestedShape.LISTS_AND_QUOTES | 2 * MarkdownLimits.LIST_DEPTH + 1 || false
    }

    def 'two sibling lists each as deep as the limit are not summed'() {
        given:
        String listAtLimit = NestedShape.BULLET_LISTS.markdown(MarkdownLimits.LIST_DEPTH)
        Node tree = treeOf(listAtLimit + '\n\nbreak\n\n' + listAtLimit)

        when:
        MarkdownScan.Outcome outcome = MarkdownScan.forTree(tree)
                .maximumNesting(DEFAULT_LIMITS.maximumNesting())
                .maximumListDepth(MarkdownLimits.LIST_DEPTH)
                .maximumNodes(DEFAULT_LIMITS.maximumNodes())
                .cancelledWhen({ false })
                .build()
                .scan()

        then:
        outcome instanceof MarkdownScan.Outcome.Complete
    }
}
