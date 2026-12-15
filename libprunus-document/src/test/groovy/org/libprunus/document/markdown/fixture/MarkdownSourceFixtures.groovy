package org.libprunus.document.markdown.fixture

import org.commonmark.ext.footnotes.FootnoteDefinition
import org.commonmark.ext.footnotes.FootnoteReference
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.Text
import org.libprunus.document.markdown.MarkdownBudget
import org.libprunus.document.markdown.MarkdownInsertions
import org.libprunus.document.markdown.MarkdownParse
import org.libprunus.document.markdown.MarkdownParsing
import org.libprunus.document.markdown.MarkdownSource
import org.libprunus.document.markdown.MarkdownTree
import org.libprunus.document.rendering.MarkdownLimits

final class MarkdownSourceFixtures {
    private static final MarkdownLimits LIMITS = MarkdownLimits.builder().build()

    static MarkdownTree parse(String source) {
        def result = MarkdownParsing.parse(source, MarkdownBudget.create(LIMITS, { false }))
        assert result instanceof MarkdownParse.Parsed
        result.tree()
    }

    static MarkdownInsertions.Slot slot(int ordinal, int start, int endExclusive) {
        MarkdownInsertions.Slot.builder().ordinal(ordinal).start(start).endExclusive(endExclusive).build()
    }

    static List<?> locations(MarkdownTree tree, List<MarkdownInsertions.Slot> slots) {
        def result = MarkdownInsertions.locate(tree, slots)
        assert result instanceof MarkdownInsertions.Result.Located
        assert result.positions().size() == slots.size()
        result.positions()
    }

    static List<String> fragments(MarkdownSource.Result result) {
        assert result instanceof MarkdownSource.Result.Ready
        List<String> fragments = []
        MarkdownSource.append(result.plan(), { String fragment -> fragments.add(fragment) })
        fragments
    }

    static List<Node> children(Node parent) {
        List<Node> nodes = []
        for (Node child = parent.firstChild; child != null; child = child.next) {
            nodes.add(child)
        }
        nodes
    }

    static List<Node> descendants(Node parent) {
        children(parent).collectMany { node -> [node] + descendants(node) }
    }

    static List<String> shapeOf(String source) {
        def nodes = descendants(parse(source).root())
        def labels = nodes.findAll { it instanceof FootnoteDefinition }*.label
        nodes.collect { node ->
            switch (node) {
                case Text -> node.literal
                case Link -> 'Link:' + node.destination
                case Image -> 'Image:' + node.destination
                case FootnoteReference -> 'FootnoteReference:' + labels.indexOf(node.label)
                case Code, FencedCodeBlock -> node.class.simpleName + ':' + node.literal
                default -> node.class.simpleName
            }
        }
    }
}
