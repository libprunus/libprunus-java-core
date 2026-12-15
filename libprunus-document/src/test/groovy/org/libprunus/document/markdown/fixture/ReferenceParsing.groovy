package org.libprunus.document.markdown.fixture

import org.commonmark.node.Node
import org.commonmark.parser.Parser
import org.libprunus.document.markdown.MarkdownParsing

final class ReferenceParsing {
    private static final Parser REFERENCE_PARSER = MarkdownParsing.@PARSER

    static Node parse(String source) {
        REFERENCE_PARSER.parse(source)
    }
}
