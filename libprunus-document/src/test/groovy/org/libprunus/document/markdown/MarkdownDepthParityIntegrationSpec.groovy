package org.libprunus.document.markdown

import java.security.MessageDigest
import org.commonmark.ext.footnotes.FootnotesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.ListBlock
import org.commonmark.node.Node
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.commonmark.testutil.example.Example
import org.commonmark.testutil.example.ExampleReader
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownDepthParityIntegrationSpec extends Specification {
    private static final int PARSER_DEPTH = MarkdownLimits.PARSER_NESTING
    private static final int CORPUS_SIZE = 652
    private static final String CORPUS_SHA256 = '257c41ad946f7a1414a499aca402a1aa8fdac3678532266611348c1cf54f4b80'
    private static final Parser CAPPED = parser(PARSER_DEPTH)
    private static final Parser UNCAPPED = parser(Integer.MAX_VALUE)
    private static final HtmlRenderer HTML = HtmlRenderer.builder().build()

    def 'the CommonMark corpus contains every example in the pinned spec'() {
        given:
        URL resource = ExampleReader.getResource('/spec.txt')

        when:
        String digest = resource.withInputStream {
            HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(it.readAllBytes()))
        }

        then:
        verifyAll {
            digest == CORPUS_SHA256
            specExamples().size() == CORPUS_SIZE
        }
    }

    def 'preflight and the actual parser agree on the nesting of #example'() {
        given:
        String source = example.source
        Node capped = CAPPED.parse(source)
        int containerDepth = maximumContainers(capped, 0)

        when:
        MarkdownDepthPreflight result = MarkdownDepthBound.of(
                source, MarkdownLimits.builder().maximumNesting(Math.max(1, containerDepth)).build())

        then:
        verifyAll {
            HTML.render(capped) == HTML.render(UNCAPPED.parse(source))
            result in [new MarkdownDepthPreflight.Within(), new MarkdownDepthPreflight.InspectInline()]
            if (containerDepth > 1) {
                MarkdownDepthBound.of(source, MarkdownLimits.builder().maximumNesting(containerDepth - 1).build()) ==
                        new MarkdownDepthPreflight.Refused(MarkdownRefusal.NESTING_LIMIT)
            }
        }

        where:
        example << specExamples()
    }

    def 'preflight distinguishes block refusal and inline inspection at the parser guard for #shape (#over)'() {
        given:
        int depth = over ? PARSER_DEPTH + 1 : PARSER_DEPTH - 5
        String source = switch (shape) {
            case ParserGuardShape.QUOTE -> '> ' * depth + '# Heading'
            case ParserGuardShape.FOOTNOTE -> footnoteDefinitions(depth) + '# Heading'
            case ParserGuardShape.IMAGE -> '![' * depth + 'leaf' + '](target)' * depth
        }
        List<String> capped = treeShape(CAPPED.parse(source))
        List<String> uncapped = treeShape(UNCAPPED.parse(source))

        MarkdownLimits limits = shape == ParserGuardShape.FOOTNOTE
                ? MarkdownLimits.builder().build()
                : MarkdownLimits.builder().maximumNesting(PARSER_DEPTH).build()
        MarkdownDepthPreflight excess = switch (shape) {
            case ParserGuardShape.QUOTE, ParserGuardShape.FOOTNOTE ->
                new MarkdownDepthPreflight.Refused(MarkdownRefusal.NESTING_LIMIT)
            case ParserGuardShape.IMAGE -> new MarkdownDepthPreflight.InspectInline()
        }

        when:
        MarkdownDepthPreflight result = MarkdownDepthBound.of(source, limits)

        then:
        verifyAll {
            (capped != uncapped) == over
            result == (over ? excess : new MarkdownDepthPreflight.Within())
        }

        where:
        [shape, over] << [ParserGuardShape.values().toList(), [false, true]].combinations()
    }

    def 'the Word preflight refuses #shape at #depth levels exactly when the parsed tree nests lists past the bound'() {
        given:
        String source = shape.markdown(depth)
        int parsedListDepth = maximumLists(UNCAPPED.parse(source), 0)

        when:
        MarkdownDepthPreflight result = MarkdownDepthBound.forWord(
                source, MarkdownLimits.builder().maximumNesting(Integer.MAX_VALUE).build())

        then:
        verifyAll {
            result == (parsedListDepth > MarkdownLimits.LIST_DEPTH ?
                    new MarkdownDepthPreflight.Refused(MarkdownRefusal.NESTING_LIMIT) :
                    new MarkdownDepthPreflight.Within())
        }

        where:
        [shape, depth] << [
                NestedShape.values().toList(),
                1..(2 * MarkdownLimits.LIST_DEPTH + 3)
        ].combinations()
    }

    private static Parser parser(int limit) {
        Parser.builder()
                .extensions([FootnotesExtension.create()])
                .maxOpenBlockParsers(limit)
                .maxInlineNesting(limit)
                .build()
    }

    private static List<Example> specExamples() {
        ExampleReader.readExamples(ExampleReader.getResource('/spec.txt'))
    }

    private static int maximumContainers(Node node, int parentDepth) {
        int depth = parentDepth + (node instanceof BlockQuote || node instanceof ListBlock ? 1 : 0)
        int maximum = depth
        for (Node child = node.firstChild; child != null; child = child.next) {
            maximum = Math.max(maximum, maximumContainers(child, depth))
        }
        maximum
    }

    private static int maximumLists(Node node, int parentDepth) {
        int depth = parentDepth + (node instanceof ListBlock ? 1 : 0)
        int maximum = depth
        for (Node child = node.firstChild; child != null; child = child.next) {
            maximum = Math.max(maximum, maximumLists(child, depth))
        }
        maximum
    }

    private static List<String> treeShape(Node root) {
        List<String> shape = []
        Node node = root
        while (node != null) {
            shape.add(node.toString())
            if (node.firstChild != null) {
                node = node.firstChild
            } else {
                while (node.next == null && node.parent != null) {
                    shape.add('end')
                    node = node.parent
                }
                node = node.next
            }
        }
        shape
    }

    private static String footnoteDefinitions(int depth) {
        (1..depth).collect { "[^${it}]: " }.join()
    }

    private enum ParserGuardShape {
        QUOTE,
        FOOTNOTE,
        IMAGE
    }
}
