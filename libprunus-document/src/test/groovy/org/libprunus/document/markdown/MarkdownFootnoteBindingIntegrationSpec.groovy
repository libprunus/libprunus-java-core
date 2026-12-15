package org.libprunus.document.markdown

import org.commonmark.ext.footnotes.FootnoteDefinition
import org.libprunus.document.rendering.MarkdownLimits
import spock.lang.Specification

class MarkdownFootnoteBindingIntegrationSpec extends Specification {
    private static final MarkdownLimits DEFAULT_LIMITS = MarkdownLimits.builder().build()
    private static final String REFERENCE_LABEL = 'NoTe'
    private static final String SELECTED_LABEL = 'note'
    private static final String DUPLICATE_LABEL = 'NOTE'

    private enum LabelScenario {
        EMPTY_LABEL,
        OUTER_SPACES_TRIMMED,
        CASE_FOLDED,
        SHARP_S_FOLDED,
        DEFINITION_LABEL_WITH_SPACE
    }

    def 'recognizes footnote definitions and binds references for #scenario'() {
        given:
        String source = "Text[^${referenceLabel}] and [^missing].\n\n[^${definitionLabel}]: Note."
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownTree tree = (result as MarkdownParse.Parsed).tree()
        def definition = tree.root().lastChild
        verifyAll {
            (definition instanceof FootnoteDefinition) == definitionExpected
            tree.holdsFootnotes() == bindingExpected
            tree.referencedDefinitions().values().toList() == (bindingExpected ? [definition] : [])
        }

        where:
        scenario                                  | referenceLabel | definitionLabel || definitionExpected | bindingExpected
        LabelScenario.EMPTY_LABEL                  | ''             | 'A'             || true               | false
        LabelScenario.OUTER_SPACES_TRIMMED          | ' a '          | 'A'             || true               | true
        LabelScenario.CASE_FOLDED                   | 'MiXed'        | 'MIXED'         || true               | true
        LabelScenario.SHARP_S_FOLDED                 | 'ß'            | 'SS'            || true               | true
        LabelScenario.DEFINITION_LABEL_WITH_SPACE  | 'a b'          | 'A B'           || false              | false
    }

    def 'indexes repeated references to the nested duplicate that the parser closes first'() {
        given:
        List<String> visibleReferences = ["One[^${REFERENCE_LABEL}]", "two[^${REFERENCE_LABEL}]"]
        String selectedSource = "[^${SELECTED_LABEL}]: Chosen with [^hidden]."
        String duplicateSource = "[^${DUPLICATE_LABEL}]: Outer."
        String source = [
            visibleReferences.join(' ') + ' and [^missing].',
            duplicateSource + '\n\n    ' + selectedSource,
            '[^hidden]: Hidden.'
        ].join('\n\n')
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        MarkdownTree tree = (MarkdownParsing.parse(source, budget) as MarkdownParse.Parsed).tree()
        def root = tree.root()
        def duplicate = root.firstChild.next as FootnoteDefinition
        def selected = duplicate.lastChild as FootnoteDefinition

        when:
        MarkdownScan.Outcome outcome = MarkdownScan.forTree(root)
                .maximumNesting(DEFAULT_LIMITS.maximumNesting())
                .maximumNodes(DEFAULT_LIMITS.maximumNodes())
                .cancelledWhen({ false })
                .build()
                .scan()

        then:
        MarkdownScan.Outcome.Complete complete = outcome as MarkdownScan.Outcome.Complete
        def indexed = complete.referenced()[REFERENCE_LABEL]
        verifyAll {
            complete.referenced().keySet() == ([REFERENCE_LABEL] as Set)
            indexed?.is(selected)
            !indexed?.is(duplicate)
            complete.references() == visibleReferences.size()
        }
    }
}
