package org.libprunus.document.markdown

import org.commonmark.ext.footnotes.FootnoteDefinition
import org.commonmark.ext.footnotes.FootnoteReference
import org.commonmark.node.Node
import org.libprunus.document.rendering.MarkdownLimits
import spock.lang.Specification

class MarkdownTreeSpec extends Specification {
    private static final String SOURCE =
            '# Heading\n\nOne[^a] and two[^a].\n\n|x|y|\n|-|-|\n|p|q|\n\n[^a]: Note.'

    private static List<Node> descendants(Node root) {
        List<Node> found = [root]
        for (Node child = root.firstChild; child != null; child = child.next) {
            found.addAll(descendants(child))
        }
        found
    }

    private static MarkdownTree parseTree(String source) {
        MarkdownBudget budget = MarkdownBudget.create(MarkdownLimits.builder().build(), { false })
        (MarkdownParsing.parse(source, budget) as MarkdownParse.Parsed).tree()
    }

    def 'keeps node order shape and footnote identity within one parsed value'() {
        given:
        MarkdownTree otherValue = parseTree(SOURCE)

        when:
        MarkdownTree tree = parseTree(SOURCE)

        then:
        List<String> rootKinds = []
        for (Node child = tree.root().firstChild; child != null; child = child.next) {
            rootKinds.add(child.class.simpleName)
        }
        List<FootnoteReference> references =
                descendants(tree.root()).findAll { it instanceof FootnoteReference }
        List<FootnoteDefinition> definitions =
                descendants(tree.root()).findAll { it instanceof FootnoteDefinition }
        FootnoteDefinition bound = tree.referencedDefinitions()['a']
        verifyAll {
            rootKinds == ['Heading', 'Paragraph', 'TableBlock', 'FootnoteDefinition']
            tree.shape() == MarkdownShape.BLOCK
            tree.holdsFootnotes()
            references*.label == ['a', 'a']
            definitions.size() == 1
            tree.referencedDefinitions().keySet() == ['a'] as Set
            bound.is(definitions[0])
            !bound.is(otherValue.referencedDefinitions()['a'])
            !tree.root().is(otherValue.root())
        }
    }
}
