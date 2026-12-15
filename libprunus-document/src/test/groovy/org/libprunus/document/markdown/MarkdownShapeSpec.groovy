package org.libprunus.document.markdown

import org.commonmark.node.Node
import org.libprunus.document.rendering.MarkdownLimits
import spock.lang.Specification

class MarkdownShapeSpec extends Specification {
    def 'distinguishes empty single paragraph and block content including definition only input'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(MarkdownLimits.builder().build(), { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownTree tree = (result as MarkdownParse.Parsed).tree()
        List<String> rootKinds = []
        for (Node child = tree.root().firstChild; child != null; child = child.next) {
            rootKinds.add(child.class.simpleName)
        }
        verifyAll {
            tree.shape() == expectedShape
            rootKinds == expectedRootKinds
            tree.holdsFootnotes() == expectedFootnotes
            tree.referencedDefinitions().size() == expectedReferencedDefinitions
        }

        where:
        source                        || expectedShape      | expectedRootKinds                 | expectedFootnotes | expectedReferencedDefinitions
        ''                            || MarkdownShape.INLINE | []                                | false             | 0
        'Plain text.'                 || MarkdownShape.INLINE | ['Paragraph']                     | false             | 0
        '*Plain* and **strong**'      || MarkdownShape.INLINE | ['Paragraph']                     | false             | 0
        'First.\n\nSecond.'           || MarkdownShape.BLOCK  | ['Paragraph', 'Paragraph']        | false             | 0
        '# Heading'                   || MarkdownShape.BLOCK  | ['Heading']                       | false             | 0
        '| a |\n|---|\n| b |'        || MarkdownShape.BLOCK  | ['TableBlock']                    | false             | 0
        '[^a]: Unused.'              || MarkdownShape.BLOCK  | ['FootnoteDefinition']           | false             | 0
        '[label]: /target'            || MarkdownShape.BLOCK  | ['LinkReferenceDefinition']      | false             | 0
        'Text[^a].\n\n[^a]: Note.'   || MarkdownShape.BLOCK  | ['Paragraph', 'FootnoteDefinition'] | true            | 1
    }
}
