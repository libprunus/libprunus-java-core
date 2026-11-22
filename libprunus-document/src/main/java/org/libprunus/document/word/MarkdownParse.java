package org.libprunus.document.word;

sealed interface MarkdownParse {
    record Parsed(ParsedMarkdown markdown) implements MarkdownParse {}

    record Refused(WordValueRefusal reason) implements MarkdownParse {}
}
