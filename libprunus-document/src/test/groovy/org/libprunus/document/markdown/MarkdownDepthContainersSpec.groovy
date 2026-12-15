package org.libprunus.document.markdown

import org.commonmark.node.Heading
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.libprunus.document.markdown.MarkdownDepthRules.Container
import org.libprunus.document.markdown.fixture.ReferenceParsing
import org.libprunus.document.rendering.MarkdownLimits
import spock.lang.Specification

class MarkdownDepthContainersSpec extends Specification {

    def 'matches the list but closes its empty item at a blank line without creating a paragraph'() {
        given:
        String source = '-\n\n# Reset'
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        MarkdownDepthContainers containers = new MarkdownDepthContainers(
                syntax, source.length(), MarkdownLimits.PARSER_NESTING)
        startItem(syntax, containers, 0, source.indexOf('\n'))
        int blankStart = source.indexOf('\n') + 1
        syntax.beginLine(blankStart, blankStart)
        Node list = ReferenceParsing.parse(source).firstChild

        when:
        int matched = containers.match()
        containers.closeTo(matched)

        then:
        verifyAll {
            matched == 1
            [containers.depth(), containers.containerNesting(), containers.listDepth()] == [1, 1, 1]
            list instanceof ListBlock
            list.firstChild instanceof ListItem
            list.firstChild.firstChild == null
            list.firstChild.next == null
            list.next instanceof Heading
            list.next.next == null
        }
    }

    def 'a changed bullet marker opens a sibling list at the same depth'() {
        given:
        String source = '- first\n+ second\n# Reset'
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        MarkdownDepthContainers containers = new MarkdownDepthContainers(
                syntax, source.length(), MarkdownLimits.PARSER_NESTING)
        int firstEnd = source.indexOf('\n')
        startItem(syntax, containers, 0, firstEnd)
        containers.prepareParent()
        int secondStart = firstEnd + 1
        syntax.beginLine(secondStart, source.indexOf('\n', secondStart))
        containers.closeTo(containers.match())
        syntax.findNonSpace()
        assert syntax.list(false)
        Node first = ReferenceParsing.parse(source).firstChild

        when:
        containers.open(Container.LIST_ITEM)

        then:
        verifyAll {
            [containers.depth(), containers.containerNesting(), containers.listDepth()] == [2, 1, 1]
            syntax.contentStart() == source.indexOf('second')
            first instanceof ListBlock
            first.next instanceof ListBlock
            first.firstChild.firstChild.firstChild.literal == 'first'
            first.next.firstChild.firstChild.firstChild.literal == 'second'
            first.next.next instanceof Heading
            first.next.next.next == null
        }
    }

    private static void startItem(MarkdownDepthSyntax syntax, MarkdownDepthContainers containers, int start, int end) {
        syntax.beginLine(start, end)
        syntax.findNonSpace()
        assert syntax.list(false)
        containers.open(Container.LIST_ITEM)
    }
}
